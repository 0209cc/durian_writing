package com.liulian.writing

import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.HttpUrl

// tawcroot 将父线程的生命周期与进程关联。启动线程一直等待真正退出，
// 另用两个协程排空 stdout/stderr；重复启动之前必须等上一个进程完全停止。
internal class WebHost(private val linux: LinuxRuntime, private val console: EngineConsole) {
    private val launch = CompletableDeferred<HttpUrl>()
    private val shutdown = CompletableDeferred<Unit>()
    private lateinit var job: Job
    val running get() = job.isActive && !shutdown.isCompleted
    lateinit var client: WritingWeb
        private set

    suspend fun start(scope: CoroutineScope, dir: File, plugins: String, exited: (WebHost) -> Unit) {
        val id = UUID.randomUUID().toString()
        val args = listOf(linuxNode, "--import", "./bridge.mjs", linuxDsh, "web", "--host", "127.0.0.1", "--port", "0", "--no-open")
        job = scope.launch(Dispatchers.IO) {
            try {
                val builder = linux.process(dir, args)
                builder.environment()["WRITING_TURN"] = id
                builder.environment()["WRITING_PLUGINS"] = plugins
                run(console.start(builder))
            } catch (e: Exception) {
                if (!launch.completeExceptionally(e) && e !is CancellationException) console.failure("DSH Web", e)
            } finally {
                launch.completeExceptionally(IllegalStateException("DSH stopped"))
                val home = dir.resolve("rootfs/root")
                runCatching { home.resolve("turn-$id").removeEngineTree(home) }
                    .onFailure { console.failure("清理 DSH Web", it) }
            }
        }
        job.invokeOnCompletion { exited(this) }
        try {
            withTimeout(90000) {
                val url = launch.await()
                client = withContext(Dispatchers.IO) { WritingWeb.connect(url) }
                check(job.isActive)
                console.append("DSH Web · /api/writing/health 200 · $dshVersion")
            }
        } catch (e: Exception) {
            stop()
            throw e
        }
    }

    private suspend fun run(process: Process) = coroutineScope {
        val closer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { shutdown.await() } finally {
                runCatching { process.outputStream.close() }
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }
        val readers = listOf(false, true).map { stderr -> launch(Dispatchers.IO) {
            val stream = if (stderr) process.errorStream else process.inputStream
            try {
                console.drain(stream, stderr) { line ->
                    webLaunch(line)?.let { launch.complete(it) }
                }
            } catch (e: java.io.IOException) {
                if (!shutdown.isCompleted) console.failure(if (stderr) "stderr" else "stdout", e)
                if (process.isAlive) shutdown.complete(Unit)
            }
        } }
        val exit = process.waitFor()
        closer.cancel()
        readers.joinAll()
        console.append("[exit $exit]")
        launch.completeExceptionally(InstallExit(exit))
    }

    suspend fun stop() = withContext(NonCancellable) {
        shutdown.complete(Unit)
        job.join()
    }
}
