package com.liulian.writing

import android.content.Context
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** 报错时不显示服务返回的原文或提示词或网址参数或密钥 */
internal class CreationError(message: String) : IOException(message)

private const val imagePath = "/images/generations"
private const val imageLimit = 24 * 1024 * 1024

internal data class ArtRoute(
    val endpoint: String = "",
    val model: String = "",
    val key: String = "",
    val size: String = "",
    val quality: String = "",
    val format: String = "",
) {
    override fun toString() = "ArtRoute(redacted)"

    fun url(edit: Boolean = false): HttpUrl {
        val url = endpoint.trim().trimEnd('/').toHttpUrlOrNull()
        if (
            url == null ||
                !url.isHttps ||
                url.username.isNotEmpty() ||
                url.password.isNotEmpty() ||
                url.query != null ||
                url.fragment != null ||
                url.encodedPath.endsWith("/chat/completions")
        )
            throw CreationError("请填写 HTTPS 生图地址，不含账号、查询参数或片段")
        val base = url.encodedPath.removeSuffix(imagePath).removeSuffix("/images/edits").trimEnd('/')
        return url.newBuilder().encodedPath(base + if (edit) "/images/edits" else imagePath).build()
    }

    fun validate() {
        url()
        if (model.isBlank() || model.any(Char::isISOControl)) throw CreationError("请填写生图模型 ID")
        if (key.isEmpty() || key.any { it.code !in 33..126 }) throw CreationError("请填写有效的生图 API Key")
        if (size.isNotBlank() && !Regex("[1-9]\\d{1,4}x[1-9]\\d{1,4}|auto").matches(size))
            throw CreationError("尺寸请填宽x高，例如 1024x1536，或留空")
        if (format !in listOf("", "url", "b64_json")) throw CreationError("请选择支持的图片格式")
    }

    fun encode() =
        JSONObject()
            .put("endpoint", endpoint)
            .put("model", model)
            .put("key", key)
            .put("size", size)
            .put("quality", quality)
            .put("format", format)
            .toString()

    fun request(prompt: String): Request {
        validate()
        if (prompt.isBlank()) throw CreationError("请先填写画面描述")
        val json = JSONObject().put("prompt", prompt.trim()).put("model", model).put("n", 1)
        if (size.isNotEmpty()) json.put("size", size)
        if (quality.isNotEmpty()) json.put("quality", quality)
        if (format.isNotEmpty()) json.put("response_format", format)
        return Request.Builder()
            .url(url())
            .header("Authorization", "Bearer $key")
            .post(json.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }

    fun editRequest(prompt: String, reference: ByteArray, background: ByteArray?): Request {
        validate()
        if (
            prompt.isBlank() ||
                reference.size !in 1..imageLimit ||
                (background != null && background.size !in 1..imageLimit)
        )
            throw CreationError("请检查参考封面与改图要求")
        val jpeg = "image/jpeg".toMediaType()
        val form =
            MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", model)
                .addFormDataPart("prompt", prompt)
                .addFormDataPart("n", "1")
                .addFormDataPart(
                    if (background == null) "image" else "image[]",
                    "cover.jpg",
                    reference.toRequestBody(jpeg),
                )
        if (background != null) form.addFormDataPart("image[]", "background.jpg", background.toRequestBody(jpeg))
        if (size.isNotEmpty()) form.addFormDataPart("size", size)
        if (quality.isNotEmpty()) form.addFormDataPart("quality", quality)
        if (format.isNotEmpty()) form.addFormDataPart("response_format", format)
        return Request.Builder().url(url(edit = true)).header("Authorization", "Bearer $key").post(form.build()).build()
    }

    companion object {
        fun decode(data: JSONObject) =
            ArtRoute(
                data.getString("endpoint"),
                data.getString("model"),
                data.getString("key"),
                data.optString("size"),
                data.optString("quality"),
                data.optString("format"),
            )
    }
}

internal suspend fun readArtRoute(context: Context): ArtRoute? =
    withContext(Dispatchers.IO) {
        try {
            Vault(context, images = true).read()?.let(ArtRoute::decode)
        } catch (_: Exception) {
            throw CreationError("无法读取生图配置，请重新设置")
        }
    }

internal suspend fun imageModelLabel(context: Context): String =
    try {
        readArtRoute(context)?.model.orEmpty()
    } catch (_: CreationError) {
        ""
    }

private val artClient by lazy {
    OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .callTimeout(5, TimeUnit.MINUTES)
        .build()
}

internal suspend fun OkHttpClient.boundedBytes(request: Request, limit: Int): ByteArray =
    suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) =
                    cont.resumeWithException(CreationError("图片请求失败或超时，请检查网络与服务地址"))

                override fun onResponse(call: Call, response: Response) {
                    val bytes =
                        try {
                            response.use {
                                if (!it.isSuccessful)
                                    throw CreationError(
                                        when (it.code) {
                                            401,
                                            403 -> "图片访问被拒绝，请检查密钥与模型权限"
                                            402 -> "生图账户余额不足"
                                            429 -> "请求过于频繁或额度不足"
                                            else -> "图片请求失败（HTTP ${it.code}），请检查地址、模型及可选参数"
                                        }
                                    )
                                val body = it.body ?: throw CreationError("未收到图片数据")
                                val src = body.source()
                                if (body.contentLength() > limit || src.request(limit + 1L))
                                    throw CreationError("图片超过 24 MiB，请调低尺寸")
                                src.readByteArray()
                            }
                        } catch (e: Exception) {
                            return cont.resumeWithException(e as? CreationError ?: CreationError("图片传输中断"))
                        }
                    cont.resume(bytes)
                }
            }
        )
    }

/** 收费请求不自动重试而带签名的下载链接也不附加接口密钥 */
internal suspend fun requestArt(
    route: ArtRoute,
    prompt: String,
    client: OkHttpClient = artClient,
    reference: ByteArray? = null,
    background: ByteArray? = null,
): ByteArray =
    withContext(Dispatchers.IO) {
        try {
            val request =
                if (reference == null) route.request(prompt) else route.editRequest(prompt, reference, background)
            val packet = JSONObject(client.boundedBytes(request, imageLimit * 4 / 3 + 65536).toString(Charsets.UTF_8))
            val item = packet.optJSONArray("data")?.optJSONObject(0) ?: throw CreationError("未返回图片，请检查图片模型与接口兼容性")
            val b64 = item.opt("b64_json") as? String
            val result =
                if (!b64.isNullOrBlank()) {
                    Base64.getDecoder()
                        .decode(b64.substringAfter(";base64,").trim().replace("\n", "").replace("\r", ""))
                } else {
                    val link = item.optString("url").toHttpUrlOrNull()
                    if (link == null || !link.isHttps || link.username.isNotEmpty() || link.password.isNotEmpty())
                        throw CreationError("未返回 Base64 图片或有效的 HTTPS 图片链接")
                    client.boundedBytes(Request.Builder().url(link).build(), imageLimit)
                }
            if (result.size !in 1..imageLimit) throw CreationError("图片为空或超过 24 MiB")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: CreationError) {
            throw e
        } catch (_: Exception) {
            throw CreationError("无法解析图片，请检查服务的响应格式")
        }
    }

internal suspend fun generateCoverImage(context: Context, prompt: String): ByteArray =
    requestArt(readArtRoute(context) ?: throw CreationError("请先设置生图 API"), prompt)

// 每个步骤都独立请求而不夹带其他作品或附件或聊天记录
internal suspend fun generateWritingText(vm: Notebook, prompt: String) = generateWritingText(vm.route, prompt)

internal suspend fun generateWritingText(route: Route, prompt: String): String {
    if (route.model.isBlank() || route.endpoint.isBlank()) throw CreationError("请先在模型管理中配置文本模型")
    return withContext(Dispatchers.IO) {
        val client = ModelClient(route)
        try {
            val body =
                JSONObject()
                    .put("model", route.model)
                    .put(
                        "messages",
                        JSONArray().put(JSONObject().put("role", "user").put("content", prompt)),
                    )
            val reply = client.request(body.toString()) {}
            val choice = JSONObject(reply).getJSONArray("choices").getJSONObject(0)
            if (choice.optString("finish_reason") in listOf("length", "content_filter"))
                throw CreationError("内容不完整，请缩短要求后重试")
            val text = choice.getJSONObject("message").opt("content") as? String
            if (text.isNullOrBlank()) throw CreationError("模型没有返回文本")
            text.trim()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CreationError) {
            throw e
        } catch (_: Exception) {
            throw CreationError(client.failure ?: "文本响应异常，请检查模型配置后重试")
        }
    }
}
