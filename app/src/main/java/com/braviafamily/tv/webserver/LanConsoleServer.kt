package com.braviafamily.tv.webserver

import android.graphics.Bitmap
import android.util.Base64
import com.braviafamily.tv.BraviaFamilyApp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.security.SecureRandom

fun qrBitmap(text: String): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 600, 600)
    val pixels = IntArray(matrix.width * matrix.height) {
        if (matrix[it % matrix.width, it / matrix.width]) 0xff0a0e16.toInt() else -1
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}

fun qrData(text: String): String = ByteArrayOutputStream().use {
    qrBitmap(text).compress(Bitmap.CompressFormat.PNG, 100, it)
    "data:image/png;base64," + Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
}

class LanConsoleServer(
    private val ip: String, port: Int, actions: ConsoleActions, private val page: String,
    private val token: String
) : NanoHTTPD(ip, port) {
    constructor(app: BraviaFamilyApp, ip: String, session: com.braviafamily.tv.data.quark.QuarkQrSessionManager) :
        this(ip, 8765, FamilyActions(app, session),
        app.assets.open("web/index.html").bufferedReader().use { it.readText() },
        Base64.encodeToString(ByteArray(24).also { SecureRandom().nextBytes(it) },
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))

    val url get() = "http://$ip:$listeningPort"
    val pairingUrl get() = "$url/#$token"
    private val routes by lazy { ConsoleRoutes(actions, url, token) }

    override fun serve(session: IHTTPSession): Response {
        val headers = session.headers
        val response = when {
            headers["host"] != url.removePrefix("http://") -> newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "")
            session.method == Method.GET && session.uri == "/" ->
                newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page)
            // Same-origin GET commonly omits Origin. Require the exact host and pairing token
            // even then. A supplied cross-origin value is always rejected.
            session.method == Method.GET && session.uri in listOf("/api/quark/qr/status", "/api/state") -> {
                val origin = headers["origin"] ?: url
                val reply = routes.serve(session.uri, origin, headers["x-family-token"], "{}")
                newFixedLengthResponse(Response.Status.lookup(reply.code), "application/json; charset=utf-8", reply.json)
            }
            session.method == Method.POST && headers["content-type"]?.startsWith("application/json") == true &&
                headers["transfer-encoding"] == null -> {
                val size = headers["content-length"]?.toIntOrNull() ?: -1
                val reply = if (size in 1..4194304) {
                    val bytes = ByteArray(size)
                    DataInputStream(session.inputStream).readFully(bytes)
                    routes.serve(session.uri, headers["origin"], headers["x-family-token"], bytes.decodeToString())
                } else Reply(400, "{}")
                newFixedLengthResponse(Response.Status.lookup(reply.code), "application/json; charset=utf-8", reply.json)
            }
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")
        }
        response.addHeader("Cache-Control", "no-store")
        response.addHeader("Referrer-Policy", "no-referrer")
        response.addHeader("X-Frame-Options", "DENY")
        response.addHeader("Content-Security-Policy", "default-src 'self'; img-src data:; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'none'")
        response.closeConnection(true)
        return response
    }
}
