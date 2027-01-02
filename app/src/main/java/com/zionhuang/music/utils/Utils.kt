package com.zionhuang.music.utils

import timber.log.Timber

fun reportException(throwable: Throwable) {
    Timber.e(throwable, "Unhandled exception")
}
