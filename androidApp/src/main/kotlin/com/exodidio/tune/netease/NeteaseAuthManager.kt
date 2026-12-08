package com.exodidio.tune.netease

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.exodidio.tune.sync.LibrarySyncProtocol
import com.exodidio.tune.sync.writeTextAtomically
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

internal object NeteaseAuthManager {
    private const val PREFS = "netease"
    private const val KEY_COOKIE = "cookie"
    private const val ACCOUNT_FILE = "netease-account.json"
    private const val VERIFY_COOLDOWN_MS = 45_000L
    private const val FOREGROUND_VERIFY_INTERVAL_MS = 15 * 60_000L

    private val _loggedIn = MutableStateFlow(false)
    val loggedIn: StateFlow<Boolean> = _loggedIn.asStateFlow()

    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired.asStateFlow()

    private val _loginGeneration = MutableStateFlow(0)
    val loginGeneration: StateFlow<Int> = _loginGeneration.asStateFlow()

    private val _reloginPromptNonce = MutableStateFlow(0)
    val reloginPromptNonce: StateFlow<Int> = _reloginPromptNonce.asStateFlow()

    private val _accountInfo = MutableStateFlow<NeteaseClient.AccountInfo?>(null)
    val accountInfo: StateFlow<NeteaseClient.AccountInfo?> = _accountInfo.asStateFlow()

    private var accountInfoJob: Job? = null
    private var verifySessionJob: Job? = null
    @Volatile private var accountLoadedAt = 0L
    @Volatile private var lastSessionVerifiedAt = 0L
    @Volatile private var lastSuspiciousProbeAt = 0L
    @Volatile private var phoneAuthCookie: String? = null

    fun restoreCookieState(app: Context) {
        _loggedIn.value = !cookie(app).isNullOrBlank()
    }

    fun restoreCachedAccountFromDisk(app: Context) {
        runCatching {
            LibrarySyncProtocol.json.decodeFromString<NeteaseClient.AccountInfo>(
                File(app.filesDir, ACCOUNT_FILE).readText(),
            )
        }.getOrNull()?.let { info ->
            if (_accountInfo.value == null) _accountInfo.value = info
        }
    }

    fun setAccountInfo(info: NeteaseClient.AccountInfo) {
        _accountInfo.value = info
    }

    fun markSessionExpired() {
        _sessionExpired.value = true
    }

    fun requestReloginPrompt() {
        if (_sessionExpired.value) {
            _reloginPromptNonce.value += 1
        }
    }

    fun cookie(context: Context? = NeteaseRepository.appContext): String? {
        context ?: return null
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_COOKIE, "").orEmpty()
        return value.takeIf { it.isNotBlank() }
    }

    fun verifySessionIfNeeded(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val c = cookie(app)
        if (c.isNullOrBlank()) return
        if (verifySessionJob?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSessionVerifiedAt < VERIFY_COOLDOWN_MS) return
        verifySessionJob = NeteaseRepository.ioScope.launch {
            NeteaseClient.fetchAccountInfo(c).onSuccess { info ->
                if (cookie(app) == c) {
                    _accountInfo.value = info
                    val verifiedAt = System.currentTimeMillis()
                    accountLoadedAt = verifiedAt
                    lastSessionVerifiedAt = verifiedAt
                    _sessionExpired.value = false
                    persistAccount(app, info)
                }
            }.onFailure { err ->
                if (err is NeteaseWriteException.LoginRequired && cookie(app) == c) {
                    markSessionExpired()
                }
                Log.w("NeteaseRepo", "session verify failed: ${err.message}")
            }
        }
    }

    fun probeSessionAfterSuspiciousFailure() {
        if (!_loggedIn.value || _sessionExpired.value) return
        val now = System.currentTimeMillis()
        if (now - lastSuspiciousProbeAt < VERIFY_COOLDOWN_MS) return
        lastSuspiciousProbeAt = now
        verifySessionIfNeeded(force = true)
    }

    fun onAppForeground() {
        if (!_loggedIn.value) return
        val now = System.currentTimeMillis()
        if (_sessionExpired.value || now - lastSessionVerifiedAt >= FOREGROUND_VERIFY_INTERVAL_MS) {
            verifySessionIfNeeded(force = _sessionExpired.value)
        }
    }

    fun handleSessionResultError(error: Throwable?) {
        if (error == null) return
        if (error is NeteaseWriteException.LoginRequired) {
            markSessionExpired()
        } else if (error !is java.io.IOException && _loggedIn.value) {
            probeSessionAfterSuspiciousFailure()
        }
    }

    fun clearLogin(context: Context) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_COOKIE).apply()
        NeteaseStreamManager.invalidateStreamState()
        verifySessionJob?.cancel()
        verifySessionJob = null
        accountInfoJob?.cancel()
        accountInfoJob = null
        lastSessionVerifiedAt = 0L
        lastSuspiciousProbeAt = 0L
        accountLoadedAt = 0L
        _sessionExpired.value = false
        // 先取消旧登录会话作用域中的在途请求，再开启新的干净会话作用域。
        com.exodidio.tune.TuneAppContainer.from(app).resetUserSession()
        runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies {
                NeteaseRepository.appScope.launch { runCatching { cookieManager.flush() } }
            }
            WebStorage.getInstance().deleteAllData()
        }
        NeteasePlaylistStore.clearCachedPlaylists()
        _loggedIn.value = false
        _accountInfo.value = null
        NeteaseWriteCoordinator.resetOnLogout(app)
        NeteaseFeedLoader.resetOnLogout()
        NeteaseDynamicContentManager.clearStatus()
        NeteaseRepository.appScope.launch {
            listOf(ACCOUNT_FILE, NeteaseRepository.MINE_FILE, NeteasePlaylistStore.CACHE_PLAYLIST_FILE).forEach { name ->
                File(app.filesDir, name).delete()
            }
        }
        NeteaseRepository.ioScope.launch {
            NeteaseRepository.loadHomeFeed(force = true)
            NeteaseRepository.loadDiscover(force = true)
        }
    }

    fun saveLogin(context: Context, cookie: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_COOKIE, cookie).apply()
        NeteaseStreamManager.invalidateStreamState()
        verifySessionJob?.cancel()
        verifySessionJob = null
        lastSessionVerifiedAt = System.currentTimeMillis()
        lastSuspiciousProbeAt = 0L
        _sessionExpired.value = false
        _loggedIn.value = true
        _loginGeneration.value += 1
        NeteaseWriteCoordinator.onLoginChanged()
        loadAccountInfo(force = true)
        NeteaseRepository.ioScope.launch {
            NeteaseWriteCoordinator.refreshLikedIds(force = true)
            runCatching { NeteaseRepository.loadHome(context.applicationContext) }
            NeteaseRepository.loadHomeFeed(force = true)
            NeteaseRepository.loadDiscover(force = true)
            NeteaseRepository.loadMine(force = true)
        }
    }

    suspend fun loginByCellphone(context: Context, phone: String, password: String): Result<Unit> =
        NeteaseClient.loginCellphone(phone, password).mapCatching { result ->
            if (result.code != 200) {
                error(result.message.ifBlank { "登录失败（${result.code}）" })
            }
            val cookie = result.cookie ?: error("登录成功但未拿到会话，请改用网页登录")
            saveLogin(context, cookie)
        }

    suspend fun sendSmsCode(phone: String, countryCode: String): Result<Unit> =
        NeteaseClient.sendSmsCode(phone, countryCode, phoneAuthCookie).mapCatching { result ->
            if (result.code != 200) {
                error(result.message.ifBlank { "验证码发送失败（${result.code}）" })
            }
            phoneAuthCookie = result.cookie
        }

    suspend fun loginBySmsCode(
        context: Context,
        phone: String,
        countryCode: String,
        captcha: String,
    ): Result<Unit> =
        NeteaseClient.loginBySmsCode(phone, countryCode, captcha, phoneAuthCookie).mapCatching { result ->
            if (result.code != 200) {
                error(result.message.ifBlank { "登录失败（${result.code}）" })
            }
            val cookie = result.cookie ?: error("登录成功但未拿到会话，请改用网页登录")
            saveLogin(context, cookie)
            phoneAuthCookie = null
        }

    fun loadAccountInfo(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val c = cookie(app)
        if (c.isNullOrBlank()) {
            _accountInfo.value = null
            return
        }
        if (accountInfoJob?.isActive == true) return
        if (!force && _accountInfo.value != null &&
            System.currentTimeMillis() - accountLoadedAt < NeteaseRepository.DISCOVER_TTL_MS
        ) {
            return
        }
        accountInfoJob = NeteaseRepository.ioScope.launch {
            NeteaseClient.fetchAccountInfo(c).onFailure { err ->
                if (err is NeteaseWriteException.LoginRequired && cookie(app) == c) {
                    markSessionExpired()
                }
                Log.w("NeteaseRepo", "account failed ${err.message}")
            }.onSuccess { info ->
                if (cookie(app) == c) {
                    _accountInfo.value = info
                    val now = System.currentTimeMillis()
                    accountLoadedAt = now
                    lastSessionVerifiedAt = now
                    _sessionExpired.value = false
                    persistAccount(app, info)
                }
            }
        }
    }

    fun cachedAccountUid(): String? = _accountInfo.value?.uid

    fun readPersistedAccountUid(context: Context): String? = runCatching {
        val file = File(context.filesDir, ACCOUNT_FILE)
        if (!file.isFile) return@runCatching null
        LibrarySyncProtocol.json.decodeFromString<NeteaseClient.AccountInfo>(file.readText()).uid
    }.getOrNull()

    private fun persistAccount(context: Context, info: NeteaseClient.AccountInfo) {
        runCatching {
            File(context.filesDir, ACCOUNT_FILE).writeTextAtomically(LibrarySyncProtocol.json.encodeToString(info))
        }
    }
}
