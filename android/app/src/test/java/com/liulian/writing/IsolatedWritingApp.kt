package com.liulian.writing

import android.app.Application
import java.io.File
import java.util.UUID

/** A previous Activity's final asynchronous save must never seed a later test's bookcase. */
class IsolatedWritingApp : Application() {
    private val testFiles by lazy {
        File(super.getFilesDir(), "workspace-${UUID.randomUUID()}").also { check(it.mkdirs() || it.isDirectory) }
    }
    override fun getFilesDir(): File = testFiles
}
