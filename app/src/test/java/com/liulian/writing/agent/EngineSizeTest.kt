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

    @Test fun guestPathsRejectTraversalButKeepUbuntuPackageNames() {
        for (path in listOf("", "../etc", "/etc", "a/../b", "a/./b", "a//b", "a\\b", "x\u0000"))
            assertTrue(path, runCatching { guestPath(path) }.isFailure)
        assertEquals("lib/a:amd64.list", guestPath("lib/a:amd64.list"))
    }

    @Test fun wrongLayerHashNeverWritesFiles() = kotlinx.coroutines.runBlocking {
        val root = temp.newFolder().resolve("rootfs")
        val layer = RuntimeLayer("test", "0".repeat(64), 3, 3)
        val error = runCatching { extractGuest(root, listOf(layer), { "abc".byteInputStream() }) {} }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(root.listFiles()!!.isEmpty())
    }

    @Test fun guestCleanupNeverTraversesLinks() {
        val session = temp.newFolder("session")
        val outside = temp.newFolder("outside")
        val keep = outside.resolve("keep").apply { writeText("OK") }
        val link = session.resolve("mounted").toPath()
        // Windows checkout without Developer Mode may lack permission to create symlinks.
        try { java.nio.file.Files.createSymbolicLink(link, outside.toPath()) }
        catch (e: java.nio.file.FileSystemException) { org.junit.Assume.assumeNoException(e) }
        session.removeEngineTree(temp.root)
        assertFalse(session.exists())
        assertEquals("OK", keep.readText())
    }

    @Test fun guestLayersContainVerifiedUbuntuNodeAndOfficialDsh() {
        val assets = File("src/main/assets")
        val manifest = JSONObject(assets.resolve("linux/manifest.json").readText())
        assertTrue(runCatching { linuxLayers(manifest, "x86") }.isFailure)
        val layers = listOf("arm64-v8a", "x86_64").flatMap { abi ->
            linuxLayers(manifest, abi).also { assertEquals("linux/linux-$abi.zip", it.last().asset) }
        }.distinct()
        assertEquals(3, layers.size)
        for ((name, hash, bytes, expanded) in layers) {
            val f = assets.resolve(name)
            assertEquals(bytes, f.length())
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            java.security.DigestInputStream(f.inputStream(), digest).use { it.copyTo(java.io.OutputStream.nullOutputStream()) }
            assertEquals(hash, digest.digest().joinToString("") { "%02x".format(it) })
            ZipFile(f).use { zip ->
                assertEquals(".layer.json", zip.entries().nextElement().name)
                assertEquals(expanded, zip.entries().asSequence().drop(1).sumOf { it.size })
                val common = name == "linux/linux.zip"
                for (path in listOf("usr/bin/bash", "usr/bin/apt", "usr/bin/dpkg", "opt/node/bin/node"))
                    assertEquals(path, !common, zip.getEntry(path) != null)
                assertEquals(common, zip.getEntry("opt/node/lib/node_modules/npm/bin/npm-cli.js") != null)
                assertEquals(common, zip.getEntry("$linuxPackage/lib/bin.js") != null)
            }
        }
    }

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

    @Test fun measuresOnlyRealPackageFiles() {
        val pkg = temp.newFolder("pkg")
        val nested = pkg.resolve("node_modules").apply { mkdir() }
        pkg.resolve("package.json").writeBytes(ByteArray(200))
        nested.resolve("module").writeBytes(ByteArray(284420))
        assertEquals(284620L, pkg.installedBytes())
        assertEquals("0.28 MB", engineMB(pkg.installedBytes()))
    }
}
