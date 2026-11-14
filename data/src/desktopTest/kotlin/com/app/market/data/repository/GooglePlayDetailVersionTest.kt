package com.app.market.data.repository

import com.app.market.data.remote.google.GooglePlayDelivery
import com.app.market.data.remote.google.GooglePlayRelease
import com.app.market.data.remote.google.GooglePlayVersion
import com.app.market.data.remote.google.parseGoogleDetail
import com.app.market.di.GooglePlayRepositoryAdapter
import com.app.market.domain.repository.InstalledPackagesRepository
import com.app.market.domain.exception.MarketException
import com.app.market.domain.repository.GooglePlayAppVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GooglePlayDetailVersionTest {
    private val packageName = "com.example.app"
    private val detail = parseGoogleDetail(
        """<meta property="og:url" content="https://play.google.com/store/apps/details?id=com.example.app"><meta property="og:title" content="Example - Apps on Google Play"><meta property="og:description" content="Description">""",
        packageName,
    )

    @Test fun matchingVersionPreservesWebDetail() = runTest {
        val code = 4_294_967_297L
        val result = googleDetailWithVersion(packageName, detail) {
            assertEquals(packageName, it)
            GooglePlayAppVersion(it, code, "new version")
        }
        assertEquals(detail.copy(app = detail.app.copy(versionCode = code, versionName = "new version")), result)
    }

    @Test fun mergesDeliveryVersionWithoutResolvingFilesOrFetchingWebAgain() = runTest {
        var queries = 0
        val repository = GooglePlayRepositoryAdapter(
            object : GooglePlayDelivery {
                override suspend fun queryVersion(packageName: String): GooglePlayVersion {
                    queries++
                    return GooglePlayVersion(packageName, 42, "42.0")
                }
                override suspend fun resolve(packageName: String): GooglePlayRelease = error("unexpected delivery")
            },
            InstalledPackagesRepository { emptyList() },
        ) { error("unexpected second web request") }
        val result = googleDetailWithVersion(packageName, detail, repository::queryVersion)
        assertEquals(detail.copy(app = detail.app.copy(versionCode = 42, versionName = "42.0")), result)
        assertEquals(1, queries)
    }

    @Test fun lookupFailureOrInvalidIdentityPreservesWebDetail() = runTest {
        assertEquals(detail, googleDetailWithVersion(packageName, detail) { error("network failed") })
        assertEquals(detail, googleDetailWithVersion(packageName, detail) { GooglePlayAppVersion("com.other.app", 42, "wrong") })
        assertEquals(detail, googleDetailWithVersion(packageName, detail) { GooglePlayAppVersion(it, 0, "invalid") })
        assertEquals(detail, googleDetailWithVersion(packageName, detail) { GooglePlayAppVersion(it, -1, "invalid") })
    }

    @Test fun mismatchedWebIdentityFailsAndCancellationPropagates() = runTest {
        assertFailsWith<MarketException> {
            googleDetailWithVersion("com.other.app", detail) { error("must not query") }
        }
        assertFailsWith<CancellationException> {
            googleDetailWithVersion(packageName, detail) { throw CancellationException("cancelled") }
        }
    }
}
