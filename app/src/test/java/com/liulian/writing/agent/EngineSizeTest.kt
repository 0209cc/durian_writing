package com.liulian.writing

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EngineSizeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun systemRestrictionsAreNotReportedAsStorageErrors() {
        for (stage in listOf("Linux · npm ci", "校验 DSH CLI 版本")) {
            assertTrue(installProblem(stage, InstallExit(159)).contains("SIGSYS 159"))
            assertFalse(installProblem(stage, InstallExit(1)).contains("SIGSYS"))
        }
    }

    @Test fun installationCleanupAcceptsAliasedParentsButRejectsOtherLocations() {
        val staging = temp.newFolder("staging")
        val tools = staging.resolve(".install")
        assertTrue(tools.mkdir())
        val alias = temp.root.resolve("./staging")
        assertTrue(alias.resolve(".install").isDirectDirectoryIn(alias))
        assertFalse(tools.isDirectDirectoryIn(temp.root))
        assertFalse(staging.resolve("..").isDirectDirectoryIn(staging))
        assertFalse(staging.resolve("missing").isDirectDirectoryIn(staging))
    }

    @Test fun displaysDecimalMegabytesForTheActualInstalledPayload() {
        val assets = File("src/main/assets")
        val expanded = mapOf("harness.zip" to archiveHash, "npm.zip" to npmHash).entries.sumOf { (name, hash) ->
            val file = assets.resolve(name)
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { stream ->
                val buf = ByteArray(65536)
                while (true) {
                    val count = stream.read(buf)
                    if (count < 0) break
                    digest.update(buf, 0, count)
                }
            }
            assertEquals(hash, digest.digest().joinToString("") { "%02x".format(it) })
            ZipFile(file).use { zip -> zip.entries().asSequence().sumOf { it.size } }
        }
        val bridge = assets.resolve("bridge").listFiles()!!.sumOf { it.length() }
        assertEquals(expanded + bridge, BuildConfig.HARNESS_BYTES)
        assertEquals(assets.resolve("agent.js").length(), BuildConfig.EMBEDDED_BYTES)
        assertEquals("正在安装 · 1.25 / 2.50 MB", engineProgress(1_250_000, 2_500_000))
        assertEquals("0.28 MB", engineMB(284_620))
    }
}
