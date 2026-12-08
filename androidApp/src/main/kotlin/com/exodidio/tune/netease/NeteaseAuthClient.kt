package com.exodidio.tune.netease

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal object NeteaseAuthClient {
    fun parseAccountInfoResponse(root: JsonObject): NeteaseClient.AccountInfo {
        NeteaseClient.ensureSessionOk(root)
        val code = root.stringOrNull("code")?.toIntOrNull()
        if (code != null && code != 200) {
            val msg = root.stringOrNull("message")?.takeIf(String::isNotBlank)
                ?: root.stringOrNull("msg")?.takeIf(String::isNotBlank)
                ?: "获取网易云账号失败（$code）"
            throw NeteaseWriteException.ServerError(code, msg)
        }
        val account = root["account"]?.jsonObjectOrNull()
        val profile = root["profile"]?.jsonObjectOrNull()
        val uid = account?.string("id")?.takeIf(String::isNotBlank)
            ?: profile?.string("userId")?.takeIf(String::isNotBlank)
        if (account == null || uid == null) {
            throw NeteaseWriteException.LoginRequired("登录已失效，请重新登录网易云")
        }
        return NeteaseClient.AccountInfo(
            nickname = profile?.string("nickname").orEmpty().ifBlank { "网易云用户" },
            uid = uid,
            loginName = account.string("userName"),
            createdAtMillis = account.stringOrNull("createTime")?.toLongOrNull() ?: 0L,
            avatarUrl = profile?.string("avatarUrl").orEmpty(),
            signature = profile?.string("signature").orEmpty(),
            gender = profile?.stringOrNull("gender")?.toIntOrNull() ?: 0,
        )
    }

    suspend fun fetchAccountInfo(cookie: String?): Result<NeteaseClient.AccountInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("需要登录网易云")
                val root = NeteaseWireTransport.requestWeapi("/api/nuser/account/get", emptyMap(), cookie)
                parseAccountInfoResponse(root).also { info ->
                    Log.d("NeteaseClient", "account uid=${info.uid} created=${info.createdAtMillis}")
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 扫码登录：取 unikey 与下发的 NMTID，二维码内容为网页登录链接。 */
    suspend fun createQrLogin(cookie: String? = null): Result<NeteaseLoginQr> = withContext(Dispatchers.IO) {
        runCatching {
            val (root, setCookies) = NeteaseWireTransport.requestWithCookies(
                "/api/login/qrcode/unikey",
                mapOf("type" to "3"),
                cookie,
                base = NeteaseWireTransport.QR_BASE,
            )
            val key = root.string("unikey").ifBlank { error("无法获取登录二维码") }
            val sessionCookie = NeteaseWireTransport.mergeCookies(cookie, NeteaseWireTransport.joinCookies(setCookies))
            Log.d("NeteaseAuth", "qr unikey nmtid=${sessionCookie?.contains("NMTID=") == true} code=${root.string("code")}")
            NeteaseLoginQr(key = key, url = "https://music.163.com/login?codekey=$key", cookie = sessionCookie)
        }.onFailure { Log.w("NeteaseAuth", "qr unikey failed: ${it.message}") }
    }

    /** 轮询扫码状态：800 过期 / 801 等待 / 802 已扫待确认 / 803 成功。 */
    suspend fun pollQrLogin(key: String, cookie: String?): Result<NeteaseQrStatus> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (root, setCookies) = NeteaseWireTransport.requestWithCookies(
                    "/api/login/qrcode/client/login",
                    mapOf("key" to key, "type" to "3"),
                    cookie,
                    base = NeteaseWireTransport.QR_BASE,
                )
                val code = root.string("code").toIntOrNull() ?: 800
                val message = root.string("message")
                val session = NeteaseWireTransport.mergeCookies(cookie, NeteaseWireTransport.joinCookies(setCookies))
                val verifyUrl = root["verifyUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                Log.d(
                    "NeteaseAuth",
                    "qr poll code=$code setCookie=${setCookies.size} " +
                        "musicU=${session?.contains("MUSIC_U=") == true} verifyUrl=${verifyUrl != null}",
                )
                NeteaseQrStatus(code = code, message = message, cookie = session, verifyUrl = verifyUrl)
            }.onFailure { Log.w("NeteaseAuth", "qr poll failed: ${it.message}") }
        }

    /** 发送短信验证码；下发的 cookie（NMTID 等）要带回登录请求。 */
    suspend fun sendSmsCode(
        phone: String,
        countryCode: String,
        cookie: String?,
    ): Result<NeteaseClient.SmsCodeSent> = withContext(Dispatchers.IO) {
        runCatching {
            val (root, setCookies) = NeteaseWireTransport.requestWithCookies(
                path = "/api/sms/captcha/sent",
                form = mapOf("cellphone" to phone, "ctcode" to countryCode),
                cookie = cookie,
            )
            val code = root.stringOrNull("code")?.toIntOrNull() ?: -1
            val merged = NeteaseWireTransport.mergeCookieHeader(cookie, setCookies, null)
            Log.d("NeteaseAuth", "sms code=$code hasNmtid=${merged?.contains("NMTID=") == true}")
            NeteaseClient.SmsCodeSent(
                code = code,
                message = phoneAuthMessage(code, root),
                cookie = merged,
            )
        }
    }

    /** 短信验证码登录：/api/w/login/cellphone，响应可能把 cookie 放在 body。 */
    suspend fun loginBySmsCode(
        phone: String,
        countryCode: String,
        captcha: String,
        cookie: String?,
    ): Result<NeteaseClient.NeteasePhoneLogin> = withContext(Dispatchers.IO) {
        runCatching {
            val (root, setCookies) = NeteaseWireTransport.requestWithCookies(
                path = "/api/w/login/cellphone",
                form = mapOf(
                    "phone" to phone,
                    "countrycode" to countryCode,
                    "remember" to "true",
                    "type" to "1",
                    "captcha" to captcha,
                ),
                cookie = cookie,
            )
            val code = root.stringOrNull("code")?.toIntOrNull() ?: -1
            val bodyCookie = root.stringOrNull("cookie")
            val merged = NeteaseWireTransport.mergeCookieHeader(cookie, setCookies, bodyCookie)
            Log.d("NeteaseAuth", "smsLogin code=$code session=${merged?.contains("MUSIC_U=") == true}")
            NeteaseClient.NeteasePhoneLogin(
                code = code,
                message = phoneAuthMessage(code, root),
                cookie = merged?.takeIf { it.contains("MUSIC_U=") },
            )
        }
    }

    /** 手机号 + 密码登录；走当前线格式（激进模式即 eapi + 客户端身份）。 */
    suspend fun loginCellphone(
        phone: String,
        password: String,
        countryCode: String = "86",
    ): Result<NeteaseClient.NeteasePhoneLogin> = withContext(Dispatchers.IO) {
        runCatching {
            val (root, setCookies) = NeteaseWireTransport.requestWithCookies(
                path = "/api/login/cellphone",
                form = mapOf(
                    "phone" to phone,
                    "countrycode" to countryCode,
                    "password" to NeteaseWireTransport.md5Hex(password),
                    "rememberLogin" to "true",
                ),
                cookie = null,
            )
            val code = root.stringOrNull("code")?.toIntOrNull() ?: -1
            val message = root.stringOrNull("message")
                ?: root.stringOrNull("msg")
                ?: root.stringOrNull("detail")
                ?: ""
            val joined = NeteaseWireTransport.joinCookies(setCookies)
            Log.d("NeteaseAuth", "login code=$code session=${joined?.contains("MUSIC_U=") == true}")
            NeteaseClient.NeteasePhoneLogin(
                code = code,
                message = message,
                cookie = joined?.takeIf { it.contains("MUSIC_U=") },
            )
        }
    }
}
