package com.mobilecomputing.manual_data_logger.ui

/** Runs [block] with the UI in French, then puts back the language it had. */
fun <T> inFrench(block: () -> T): T {
    val before = AppLanguage.current
    AppLanguage.current = Language.FR
    try {
        return block()
    } finally {
        AppLanguage.current = before
    }
}
