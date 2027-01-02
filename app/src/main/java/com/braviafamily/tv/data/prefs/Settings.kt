package com.braviafamily.tv.data.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.braviafamily.tv.data.db.OPERA
import com.braviafamily.tv.data.db.CINEMA
import com.google.gson.Gson
import com.google.gson.TypeAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Root(val fid: String, val name: String)
@JsonAdapter(SortAdapter::class, nullSafe = false)
enum class OperaSort(val label: String) {
    SMART("未看优先"), RECENT_ADDED("最新收录"), MOST_PLAYED("常看热度"), TITLE("按片名");

    fun next() = entries[(ordinal + 1) % entries.size]
}

class SortAdapter : TypeAdapter<OperaSort>() {
    override fun write(out: JsonWriter, value: OperaSort?) { out.value((value ?: OperaSort.SMART).name) }
    override fun read(input: JsonReader): OperaSort {
        if (input.peek() != JsonToken.STRING) {
            input.skipValue()
            return OperaSort.SMART
        }
        val name = input.nextString()
        return OperaSort.entries.firstOrNull { it.name == name } ?: OperaSort.SMART
    }
}

data class Settings(
    val opera: List<Root> = emptyList(),
    val cinema: List<Root> = emptyList(),
    val hdmi: String = "",
    val port: Int = 1,
    val boot: Boolean = false,
    val wakeMinutes: Int = 0,
    val keys: List<String> = listOf("tv", "opera", "cinema", ""),
    val lastFocus: Boolean = false,
    val tmdb: String = "https://api.themoviedb.org/3/",
    val images: String = "https://image.tmdb.org/t/p/w780/",
    val operaSort: OperaSort = OperaSort.SMART,
    val cinemaSort: OperaSort = OperaSort.SMART
) {
    fun roots(kind: String) = if (kind == OPERA) opera else cinema
    fun checked(): Settings {
        require(keys.size == 4 && keys.all { it in setOf("", "tv", "opera", "cinema") })
        require(port in 1..8 && wakeMinutes in 0..1440 && hdmi.length < 512)
        require((opera + cinema).size <= 100 && (opera + cinema).all {
            it.fid.matches(Regex("[a-zA-Z0-9_-]{1,128}")) && it.name.length in 1..512
        })
        listOf(tmdb, images).forEach {
            val url = it.toHttpUrl()
            require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
                url.fragment == null && url.query == null)
        }
        return this
    }
}

class SettingsStore(context: Context) {
    private val file = context.getSharedPreferences("family", Context.MODE_PRIVATE)
    private val gson = Gson()
    val current = MutableStateFlow(gson.fromJson(file.getString("config", null), Settings::class.java) ?: Settings())
    var lastSync: String
        get() = file.getString("last-sync", null).orEmpty()
        set(value) { file.edit().putString("last-sync", value).apply() }

    fun lastSuccess(kind: String) = file.getLong("sync-ms-$kind", 0)
    fun markSynced(kind: String, time: Long) = file.edit().putLong("sync-ms-$kind", time).apply()

    var lastCard: Int
        get() = file.getInt("card", 0).coerceIn(0, 2)
        set(value) { file.edit().putInt("card", value).apply() }

    @Synchronized fun cycleSort(kind: String) {
        val config = current.value
        update(if (kind == OPERA) config.copy(operaSort = config.operaSort.next())
            else config.copy(cinemaSort = config.cinemaSort.next()))
    }

    @Synchronized fun update(new: Settings) {
        for (kind in listOf(OPERA, CINEMA)) {
            if (current.value.roots(kind) != new.roots(kind)) markSynced(kind, 0)
        }
        file.edit().putString("config", gson.toJson(new.checked())).apply()
        current.value = new
    }

    private val key: SecretKey by lazy {
        val alias = "family-secrets"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    @Synchronized fun secret(name: String): String {
        val value = file.getString(name, null) ?: return ""
        return runCatching {
            val bytes = Base64.decode(value, Base64.NO_WRAP)
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
                updateAAD(name.toByteArray())
                doFinal(bytes, 12, bytes.size - 12).decodeToString()
            }
        }.getOrDefault("")
    }

    @Synchronized fun store(name: String, text: String) {
        val data = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key)
            updateAAD(name.toByteArray())
            iv + doFinal(text.toByteArray())
        }
        file.edit().putString(name, Base64.encodeToString(data, Base64.NO_WRAP)).apply()
    }
}
