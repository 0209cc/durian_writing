package com.liulian.writing

import android.app.Application
import java.io.File
import java.util.UUID

/** 上个页面退出后才完成的保存不能写进后续测试的书架 */
class IsolatedWritingApp : Application() {
    private val testFiles by lazy {
        File(super.getFilesDir(), "workspace-${UUID.randomUUID()}").also { check(it.mkdirs() || it.isDirectory) }
    }

    override fun getFilesDir(): File = testFiles
}
