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

    @Test fun npmDirectUsesAndroidDnsForRegistryAndRedirects() {
        val root = temp.newFolder()
        root.resolve("tmp").mkdir()
        root.resolve("tmp/npm-dns.cjs").createNewFile()
        val builder = ProcessBuilder("npm")
        val env = builder.environment().apply { clear() }
        configureNpm(builder, root, java.net.Proxy.NO_PROXY) {
            arrayOf(java.net.InetAddress.getByName("2001:db8::1"), java.net.InetAddress.getByName("192.0.2.1"))
        }
        assertEquals("https://registry.npmmirror.com/", env["npm_config_registry"])
        assertEquals("--require=/tmp/npm-dns.cjs", env["NODE_OPTIONS"])
        val records = JSONObject(env.getValue("WRITING_NPM_DNS"))
        assertEquals(setOf("registry.npmmirror.com", "cdn.npmmirror.com"), records.keys().asSequence().toSet())
        assertEquals("192.0.2.1", records.getJSONArray("cdn.npmmirror.com").getString(0))
        assertFalse(env.containsKey("HTTPS_PROXY"))
    }

    @Test fun npmProxyDoesNotRequireLocalMirrorDns() {
        val root = temp.newFolder()
        root.resolve("tmp").mkdir()
        root.resolve("tmp/npm-dns.cjs").createNewFile()
        val builder = ProcessBuilder("npm")
        val remote = java.net.InetSocketAddress.createUnresolved("proxy.test", 8080)
        configureNpm(builder, root, java.net.Proxy(java.net.Proxy.Type.HTTP, remote)) {
            assertEquals("proxy.test", it)
            arrayOf(java.net.InetAddress.getLoopbackAddress())
        }
        assertEquals("http://proxy.test:8080", builder.environment()["HTTPS_PROXY"])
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

    @Test fun guestLayersContainOnlyNpmAndOneShellPerAbi() {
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
                assertEquals(expanded, zip.entries().asSequence().sumOf { it.size })
                assertEquals(name.startsWith("linux/linux-"), zip.getEntry("bin/sh") != null)
                assertEquals(name == "linux/linux.zip", zip.getEntry("opt/npm/bin/npm-cli.js") != null)
                assertTrue(zip.getEntry("$linuxPackage/lib/bin.js") == null)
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
        assertEquals(listOf("install", "-g", "@deepseek-ai/dsh"), linuxInstall)
    }
}
