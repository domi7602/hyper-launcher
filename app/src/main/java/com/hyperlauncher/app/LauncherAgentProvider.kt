package com.hyperlauncher.app

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Base64
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Übergibt ADB-Kommandos an den Slint-Thread, der allein das Launcher-Layout verändert. */
class LauncherAgentProvider : ContentProvider() {
    companion object {
        private const val ENCODING = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        private val lock = Any()
        private var nextId = 0L
        private var pending: Request? = null

        private class Request(val id: Long, val command: JSONObject) {
            val done = CountDownLatch(1)
            var started = false
            var response: String? = null
        }

        fun take(): String = synchronized(lock) {
            val request = pending ?: return@synchronized ""
            if (request.started) return@synchronized ""
            request.started = true
            JSONObject().put("id", request.id).put("command", request.command).toString()
        }

        fun finish(id: Long, response: String) {
            synchronized(lock) {
                val request = pending ?: return
                if (request.id != id || !request.started) return
                request.response = response
                request.done.countDown()
            }
        }

        private fun error(code: String, message: String): String =
            JSONObject().put("ok", false).put("code", code).put("message", message).toString()

        private fun reply(response: String): Bundle {
            val bytes = response.toByteArray(Charsets.UTF_8)
            val payload = if (bytes.size <= 128_000) bytes else
                error("response_too_large", "Die Antwort überschreitet die Größenbegrenzung.").toByteArray(Charsets.UTF_8)
            return Bundle().apply {
                putString("response", Base64.encodeToString(payload, ENCODING))
            }
        }
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (Binder.getCallingUid() != Process.SHELL_UID) {
            throw SecurityException("Die Agenten-Schnittstelle ist nur für die ADB-Shell verfügbar.")
        }
        if (method != "command" || arg == null || arg.length > 8192) {
            return reply(error("invalid_request", "Ungültiges Kommando."))
        }
        val command = try {
            JSONObject(String(Base64.decode(arg, ENCODING), Charsets.UTF_8))
        } catch (_: IllegalArgumentException) {
            return reply(error("invalid_request", "Ungültige Kodierung."))
        } catch (_: JSONException) {
            return reply(error("invalid_request", "Ungültiges JSON."))
        }
        if (!AndroidBridge.isForeground()) {
            return reply(error("not_foreground", "HyperLaunch ist nicht im Vordergrund."))
        }
        val request = synchronized(lock) {
            if (pending != null) return reply(error("busy", "Ein anderes Kommando läuft bereits."))
            Request(++nextId, command).also { pending = it }
        }
        try {
            request.done.await(4, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return synchronized(lock) {
            pending = null
            reply(request.response ?: if (request.started) {
                error("result_unknown", "Keine Antwort erhalten. Prüfe den Zustand vor einem erneuten Versuch.")
            } else {
                error("not_ready", "HyperLaunch konnte das Kommando noch nicht entgegennehmen.")
            })
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? =
        throw UnsupportedOperationException()

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()

    override fun update(uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
