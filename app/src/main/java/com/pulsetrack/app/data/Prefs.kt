package com.pulsetrack.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.pulsetrack.app.domain.Category
import com.pulsetrack.app.domain.Classifier
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("pulse", Context.MODE_PRIVATE)

    init {
        loadCustom()
    }

    private fun loadCustom() {
        Category.custom = sp.getStringSet("custom_categories", emptySet()).orEmpty().sorted().map { Category.named(it) }
    }

    fun addCategory(label: String) {
        val clean = label.trim().take(30)
        if (clean.isEmpty() || Category.entries.any { it.label.equals(clean, true) }) return
        sp.edit().putStringSet("custom_categories", Category.custom.map { it.label }.toSet() + clean).apply()
        loadCustom()
    }

    /** Apps in a removed category fall back to their default category. */
    fun removeCategory(c: Category) {
        sp.edit().putStringSet("custom_categories", (Category.custom - c).map { it.label }.toSet())
            .remove("limit_${c.name}").apply()
        loadCustom()
    }

    var focusUntil: Long
        get() = sp.getLong("focusUntil", 0)
        set(v) = sp.edit().putLong("focusUntil", v).apply()
    var focusCategories: Set<String>
        get() = sp.getStringSet("focus_categories", null)?.toSet()
            ?: setOf(Category.SHORT_VIDEO.name, Category.SOCIAL.name, Category.GAMING.name)
        set(v) = sp.edit().putStringSet("focus_categories", v).apply()
    val focusActive get() = System.currentTimeMillis() < focusUntil

    /** 0 keeps history forever. */
    var retentionDays: Int
        get() = sp.getInt("retention", 90)
        set(v) = sp.edit().putInt("retention", v).apply()

    var trackedApps: Set<String>
        get() = sp.getStringSet("tracked", null)?.toSet() ?: Classifier.DEFAULT_TRACKED
        set(v) = sp.edit().putStringSet("tracked", v).apply()

    fun categoryOverride(pkg: String): Category? = Category.find(sp.getString("cat_$pkg", null))
    fun setCategory(pkg: String, c: Category) = sp.edit().putString("cat_$pkg", c.name).apply()

    fun limit(c: Category): Int = sp.getInt("limit_${c.name}", 0)
    fun setLimit(c: Category, minutes: Int) = sp.edit().putInt("limit_${c.name}", minutes).apply()

    fun btType(address: String): String? = sp.getString("bt_$address", null)
    fun setBtType(address: String, type: String) = sp.edit().putString("bt_$address", type).apply()

    fun nudged(c: Category, day: Long) = sp.getLong("nudged_${c.name}", -1) == day
    fun markNudged(c: Category, day: Long) = sp.edit().putLong("nudged_${c.name}", day).apply()

    var inspector: Boolean
        get() = sp.getBoolean("inspector", false)
        set(v) = sp.edit().putBoolean("inspector", v).apply()
    var inspectorDump: String
        get() = sp.getString("inspector_dump", "") ?: ""
        set(v) = sp.edit().putString("inspector_dump", v).apply()

    var provider: String
        get() = sp.getString("provider", "Gemini") ?: "Gemini"
        set(v) = sp.edit().putString("provider", v).apply()
    var model: String
        get() = sp.getString("model", "") ?: ""
        set(v) = sp.edit().putString("model", v.trim()).apply()
    var baseUrl: String
        get() = sp.getString("base_url", "https://api.openai.com/v1") ?: ""
        set(v) = sp.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    /** The API key is encrypted with a key that never leaves the Android Keystore. */
    var apiKey: String
        get() = runCatching {
            val bytes = Base64.decode(sp.getString("api_key", null) ?: return "", Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes, 0, 12))
            String(cipher.doFinal(bytes, 12, bytes.size - 12))
        }.getOrDefault("")
        set(v) {
            if (v.isBlank()) {
                sp.edit().remove("api_key").apply()
                return
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secret())
            val data = cipher.iv + cipher.doFinal(v.trim().toByteArray())
            sp.edit().putString("api_key", Base64.encodeToString(data, Base64.NO_WRAP)).apply()
        }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("pulse_api", null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder("pulse_api", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }
}
