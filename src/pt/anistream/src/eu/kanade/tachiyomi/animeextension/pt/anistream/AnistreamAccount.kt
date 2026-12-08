package eu.kanade.tachiyomi.animeextension.pt.anistream

import android.annotation.SuppressLint
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.UUID

internal const val LOGIN_REQUIRED =
    "Para assistir aos episódios, faça login na sua conta Anistream nas configurações da extensão."

private const val TAG = "AnistreamLogin"

internal const val LOGIN_EXPIRED =
    "Sua sessão do Anistream expirou. Faça login novamente nas configurações da extensão."

internal object PrefsKeys {
    const val TOKEN = "anistream_token"
    const val USER_ID = "anistream_user_id"
    const val DEVICE_ID = "anistream_device_id"
}

internal class AnistreamAccount(
    private val client: OkHttpClient,
    private val headers: Headers,
    private val apiUrl: String,
    private val preferences: android.content.SharedPreferences,
) {
    val token: String? get() = preferences.getString(PrefsKeys.TOKEN, null)?.takeIf(String::isNotEmpty)
    val userId: String? get() = preferences.getString(PrefsKeys.USER_ID, null)?.takeIf(String::isNotEmpty)

    private val deviceId: String
        get() {
            val stored = preferences.getString(PrefsKeys.DEVICE_ID, null)
            if (stored != null && DEVICE_ID_PATTERN.matches(stored)) return stored
            val generated = UUID.randomUUID().toString()
            preferences.edit().putString(PrefsKeys.DEVICE_ID, generated).apply()
            return generated
        }

    // O site fala com o Jellyfin usando este formato; token cru é rejeitado com 401.
    fun authorizedHeaders(token: String): Headers = headers.newBuilder()
        .set(
            "Authorization",
            """MediaBrowser Client="Anistream", Device="Anistream Web", DeviceId="$deviceId", """ +
                """Version="1.66.2", Token="$token"""",
        )
        .build()

    /**
     * The site login requires a Cloudflare Turnstile token, so the sign-in has to happen on the
     * real origin. The WebView runs the site's own login and we only read the resulting session.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun openLogin(context: Context) {
        val dialog = Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar)
        val webView = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            addJavascriptInterface(Bridge(dialog), "Android")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    view.evaluateJavascript(JS_TEMPLATE.replace("@@API@@", apiUrl), null)
                }
            }
            loadUrl("https://anistream.biz/login")
        }

        val close = Button(context).apply {
            text = "Fechar"
            setOnClickListener { dialog.dismiss() }
        }

        val switchAccount = Button(context).apply {
            text = "Trocar conta"
            setOnClickListener {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
                webView.loadUrl("https://anistream.biz/login")
            }
        }

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(switchAccount, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(close, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // The button goes on top: the bottom edge sits under the system gesture bar.
            addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        dialog.setContentView(root)
        dialog.window?.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
        )
        dialog.show()
    }

    fun logout(): String {
        preferences.edit()
            .remove(PrefsKeys.TOKEN)
            .remove(PrefsKeys.USER_ID)
            .apply()
        return "Você saiu da conta Anistream."
    }

    fun checkSession(): String {
        val token = token ?: return LOGIN_REQUIRED
        val uid = userId ?: return LOGIN_REQUIRED
        val response = runCatching {
            client.newCall(
                Request.Builder()
                    .url("$MEDIA_URL/Users/$uid")
                    .headers(authorizedHeaders(token))
                    .build(),
            ).execute()
        }.getOrNull() ?: return "Não foi possível verificar a sessão agora. Tente novamente."

        val message = when {
            response.isSuccessful -> "Sessão ativa. Você já pode assistir aos episódios."
            response.code == 401 || response.code == 403 -> LOGIN_EXPIRED
            else -> "Não foi possível verificar a sessão agora (HTTP ${response.code})."
        }
        response.close()
        return message
    }

    private inner class Bridge(private val dialog: Dialog) {
        private var lastErrorAt = 0L

        @JavascriptInterface
        fun debugKeys(keys: String?) {
            Log.i(TAG, "chaves do site: ${keys?.take(400)}")
        }

        private fun persist(token: String, userId: String) {
            Log.i(TAG, "token obtido (${token.length} caracteres) para usuario ${userId.take(8)}…")
            preferences.edit()
                .putString(PrefsKeys.TOKEN, token)
                .putString(PrefsKeys.USER_ID, userId)
                .apply()
            toast("Login realizado com sucesso. Você já pode assistir aos episódios.")
            val context = Injekt.get<Application>()
            android.os.Handler(context.mainLooper).post { dialog.dismiss() }
        }

        @JavascriptInterface
        fun loginSuccess(token: String, userId: String, name: String?) {
            if (!dialog.isShowing) return
            if (token.isBlank() || userId.isBlank()) return
            preferences.edit()
                .putString(PrefsKeys.TOKEN, token)
                .putString(PrefsKeys.USER_ID, userId)
                .apply()
            val who = name?.takeIf(String::isNotBlank)
            val message = if (who != null) "Conectado como $who." else "Login realizado com sucesso."
            toast(message)
            dialog.dismiss()
        }

        @JavascriptInterface
        fun loginError(message: String) {
            val now = System.currentTimeMillis()
            if (now - lastErrorAt < ERROR_DEBOUNCE_MS) return
            lastErrorAt = now
            val friendly = when {
                message.contains("verifica", ignoreCase = true) ->
                    "Falha na verificação de segurança. Recarregue a página e tente novamente."
                message.contains("credential", ignoreCase = true) ||
                    message.contains("credencia", ignoreCase = true) ||
                    message.contains("senha", ignoreCase = true) ->
                    "E-mail ou senha incorretos."
                message.contains("session", ignoreCase = true) ||
                    message.contains("sess", ignoreCase = true) ->
                    "Limite de sessões atingido. Encerre uma sessão em outro aparelho."
                else -> "Não foi possível entrar: $message"
            }
            toast(friendly)
        }

        private fun toast(text: String) {
            val context = Injekt.get<Application>()
            android.os.Handler(context.mainLooper).post {
                Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun addPreferences(screen: PreferenceScreen) {
        val context = screen.context
        val status = EditTextPreference(context).apply {
            key = "anistream_account_status"
            title = "Conta Anistream"
            isSelectable = false
            isPersistent = false
            summary = if (token != null) "Conectado" else "Desconectado"
        }
        screen.addPreference(status)

        ListPreference(context).apply {
            key = "anistream_account_actions"
            title = "Ações da conta"
            entries = arrayOf("Entrar", "Verificar sessão", "Sair")
            entryValues = arrayOf("login", "check", "logout")
            summary = "Somente a sessão é armazenada; a senha não é salva"
            setOnPreferenceChangeListener { _, value ->
                val message = when (value) {
                    "login" -> {
                        openLogin(context)
                        null
                    }
                    "check" -> checkSession()
                    "logout" -> logout()
                    else -> null
                }
                message?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                status.summary = if (token != null) "Conectado" else "Desconectado"
                false
            }
        }.also { screen.addPreference(it) }
    }

    private companion object {
        const val ERROR_DEBOUNCE_MS = 8000L
        val DEVICE_ID_PATTERN =
            Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        val JS_TEMPLATE = """
            (function () {
              if (window.__asLogin) { return; }
              window.__asLogin = true;
              var API = '@@API@@';

              var reported = false;
              function report(user) {
                if (reported) { return true; }
                if (!user || !user.AccessToken || !user.Id) { return false; }
                reported = true;
                Android.debugKeys('token encontrado (' + user.AccessToken.length + ' chars, id ' + String(user.Id).slice(0, 6) + ')');
                Android.loginSuccess(user.AccessToken, user.Id, user.Name || '');
                return true;
              }

              function stored() {
                // The site namespaces its keys (anistream:jellyfinAuth); older builds used JELLYFIN_AUTH.
                var keys = ['anistream:jellyfinAuth', 'JELLYFIN_AUTH'];
                for (var i = 0; i < keys.length; i++) {
                  var raw = null;
                  try { raw = localStorage.getItem(keys[i]); } catch (e) {}
                  if (!raw) { try { raw = sessionStorage.getItem(keys[i]); } catch (e) {} }
                  if (!raw) { continue; }
                  try {
                    var parsed = JSON.parse(raw);
                    var user = parsed.user || parsed;
                    if (user && user.AccessToken && user.Id) { return user; }
                  } catch (e) {}
                }
                return null;
              }

              var dumped = false;
              setInterval(function () {
                if (!dumped) { dumped = true; Android.debugKeys(Object.keys(localStorage).join(',')); }
                report(stored());
              }, 1200);
            })();
        """
    }
}

internal object PlaybackDeviceProfile {
    val PROFILE: JsonObject = buildJsonObject {
        put(
            "DirectPlayProfiles",
            buildJsonObject {
                put("Container", "mkv,mp4")
                put("Type", "Video")
                put("VideoCodec", "h264,hevc,av1")
                put("AudioCodec", "aac,ac3,eac3,opus,flac,mp3")
            },
        )
        put(
            "TranscodingProfiles",
            buildJsonObject {
                put("Container", "ts")
                put("Type", "Video")
                put("VideoCodec", "h264")
                put("AudioCodec", "aac")
                put("Protocol", "hls")
            },
        )
    }
}
