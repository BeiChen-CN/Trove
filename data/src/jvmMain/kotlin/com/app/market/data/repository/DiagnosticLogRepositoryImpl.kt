package com.app.market.data.repository

import com.app.market.data.platform.DebugLogging
import com.app.market.data.platform.DiagnosticEvents
import com.app.market.data.platform.diagnosticEvent
import com.app.market.domain.repository.DiagnosticLogRepository
import com.app.market.domain.repository.DiagnosticLogState
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class DiagnosticLogRepositoryImpl(
    scope: CoroutineScope,
    private val events: DiagnosticEvents = DebugLogging.diagnostics,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    directory: () -> File,
) : DiagnosticLogRepository {
    private val current = MutableStateFlow(DiagnosticLogState())
    override val state = current.asStateFlow()

    // 控制操作与事件共用同一队列，清空时已排队的记录不会稍后写回。队列满时只丢弃新日志。
    private val commands = Channel<Command>(capacity = 128, onUndeliveredElement = {
        if (it is Request) it.result.cancel()
    })
    private var listener: Listener? = null

    init {
        scope.launch(dispatcher) {
            val files = DiagnosticLogFiles(directory())
            process(files, Startup)
            var scheduled: Long? = null
            var cleanup: Job? = null
            while (isActive) {
                // 仅在最早到期的文件变化时调整定时器，避免为每条日志重启计时。
                val expiry = files.nextExpiry
                if (expiry != scheduled) {
                    cleanup?.cancel()
                    scheduled = expiry
                    if (expiry != null) {
                        cleanup = launch {
                            delay(expiry - now())
                            commands.send(Expire)
                        }
                    }
                }
                val command = commands.receive()
                process(files, command)
                if (command === Expire && !current.value.storageError) scheduled = null
            }
        }.invokeOnCompletion {
            if (events.listener === listener) events.listener = null
            commands.cancel()
        }
    }

    override suspend fun setEnabled(enabled: Boolean) = request(if (enabled) Action.Enable else Action.Disable)
    override suspend fun clear() = request(Action.Clear)

    private suspend fun request(action: Action): Boolean {
        val request = Request(action)
        commands.send(request)
        return request.result.await()
    }

    private fun process(files: DiagnosticLogFiles, command: Command) {
        if (command is Record && command.source !== listener) return
        val time = now()
        val success = disk {
            when (command) {
                Startup -> {
                    listen(files.isEnabled())
                    files.load(time)
                    if (listener != null) files.append(time, "Application started")
                }
                Expire -> files.load(time)
                is Record -> {
                    if (current.value.storageError) files.load(time)
                    files.append(time, command.event)
                }
                is Request -> when (command.action) {
                    Action.Clear -> {
                        files.load(time, clear = true)
                        listen(listener != null)
                    }
                    Action.Enable, Action.Disable -> {
                        val enable = command.action == Action.Enable
                        files.setEnabled(enable)
                        listen(enable)
                        files.load(time)
                        if (enable) files.append(time, "Recording enabled")
                    }
                }
            }
        }
        current.value = DiagnosticLogState(
            ready = true,
            enabled = listener != null,
            sizeBytes = files.sizeBytes,
            storageError = !success,
        )
        if (command is Request) command.result.complete(success)
    }

    private fun listen(enabled: Boolean) {
        listener = if (enabled) Listener() else null
        events.listener = listener
    }

    private inner class Listener : (String, String) -> Unit {
        override fun invoke(tag: String, message: String) {
            val event = diagnosticEvent(tag, message) ?: return
            commands.trySend(Record(this, event))
        }
    }

    private sealed interface Command
    private object Startup : Command
    private object Expire : Command
    private class Record(val source: Listener, val event: String) : Command
    private enum class Action { Enable, Disable, Clear }
    private class Request(val action: Action) : Command {
        val result = CompletableDeferred<Boolean>()
    }

    private inline fun disk(operation: () -> Unit): Boolean = try {
        operation()
        true
    } catch (_: IOException) {
        false
    } catch (_: DirectoryIteratorException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
