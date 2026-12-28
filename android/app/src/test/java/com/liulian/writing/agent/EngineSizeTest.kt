package com.liulian.writing

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Test

class EngineSizeTest {
    @Test fun displaysDecimalMegabytesForTheActualInstalledPayload() {
        val assets = File("src/main/assets")
        val expanded = ZipFile(assets.resolve("harness.zip")).use { zip ->
            zip.entries().asSequence().sumOf { it.size }
        }
        val bridge = assets.resolve("bridge").listFiles()!!.sumOf { it.length() }
        assertEquals(expanded + bridge, BuildConfig.HARNESS_BYTES)
        assertEquals(assets.resolve("agent.js").length(), BuildConfig.EMBEDDED_BYTES)
        assertEquals("正在安装 · 1.25 / 2.50 MB", engineProgress(1_250_000, 2_500_000))
        assertEquals("0.28 MB", engineMB(284_620))
    }
}
