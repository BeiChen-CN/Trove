package com.app.market.domain.model.preference

/** F-Droid 官方仓库的访问节点，独立于应用来源标识。 */
enum class FdroidMirror(val token: String) {
    OFFICIAL("official"),
    TUNA("tuna"),
    NJU("nju"),
    ;

    companion object {
        fun fromToken(token: String?): FdroidMirror = entries.firstOrNull { it.token == token } ?: OFFICIAL
    }
}
