package com.liulian.writing

import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EngineSizeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun systemRestrictionsAreNotReportedAsStorageErrors() {
        for (stage in listOf("自检", "校验 DSH CLI 版本")) {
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
        val manifest = JSONObject(assets.resolve("runtime/manifest.json").readText())
        val layers = listOf("arm64-v8a", "x86_64").flatMap { abi ->
            runtimeLayers(manifest, abi).also {
                assertEquals(listOf("runtime/base.zip", "runtime/engine-$abi.zip"), it.map { layer -> layer.asset })
            }
        }
        assertTrue(runCatching { runtimeLayers(manifest, "x86") }.isFailure)
        for ((name, hash, bytes, expanded) in layers.distinct()) {
            val file = assets.resolve(name)
            assertEquals(bytes, file.length())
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
            ZipFile(file).use { zip ->
                assertEquals(expanded, zip.entries().asSequence().sumOf { it.size })
                assertFalse(zip.entries().asSequence().any { it.name.startsWith(".install/") })
                val arch = if ("arm64" in name) "arm64" else "x64"
                val entry = if (name.endsWith("/base.zip")) "@deepseek-ai/dsh/lib/bin.js"
                    else "@deepseek-ai/node-addon-system-linux-$arch/bin/glibc/system.node"
                assertTrue(zip.getEntry("node_modules/$entry") != null)
            }
        }
        val bridge = assets.resolve("bridge").listFiles()!!.sumOf { it.length() }
        assertEquals(bridge, BuildConfig.BRIDGE_BYTES)
        assertEquals(assets.resolve("agent.js").length(), BuildConfig.EMBEDDED_BYTES)
        assertEquals("正在安装 · 1.25 / 2.50 MB", engineProgress(1_250_000, 2_500_000))
        assertEquals("0.28 MB", engineMB(284_620))
    }
}
