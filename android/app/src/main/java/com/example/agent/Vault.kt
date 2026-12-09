package com.example.agent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Сейф аккаунтов: логины и пароли лежат только на телефоне, зашифрованные ключом Android Keystore.
 *  ИИ видит лишь названия сервисов, а сами данные вводит приложение. */
object Vault {
    class Account(val service: String, val login: String, val password: String, val note: String = "")

    private const val ALIAS = "ghosteyes_vault"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }

    private fun enc(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun dec(s: String): String {
        val parts = s.split(":", limit = 2)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        return String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ghosteyes_vault", Context.MODE_PRIVATE)

    fun all(ctx: Context): MutableList<Account> {
        val raw = prefs(ctx).getString("data", null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(dec(raw))
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                Account(o.getString("s"), o.optString("l"), o.optString("p"), o.optString("n"))
            }
        } catch (e: Exception) { mutableListOf() }
    }

    private fun save(ctx: Context, l: List<Account>) {
        val arr = JSONArray()
        l.forEach { arr.put(JSONObject().put("s", it.service).put("l", it.login).put("p", it.password).put("n", it.note)) }
        prefs(ctx).edit().putString("data", enc(arr.toString())).apply()
    }

    fun put(ctx: Context, a: Account) {
        val l = all(ctx).filter { !it.service.equals(a.service, true) }.toMutableList()
        l.add(a)
        save(ctx, l)
    }

    fun remove(ctx: Context, service: String) {
        save(ctx, all(ctx).filter { !it.service.equals(service, true) })
    }

    /** Найти аккаунт по названию сервиса (регистр и опечатки не важны) */
    fun find(ctx: Context, service: String): Account? {
        val list = all(ctx)
        val q = AppMatch.norm(service)
        return list.firstOrNull { AppMatch.norm(it.service) == q }
            ?: list.firstOrNull { val n = AppMatch.norm(it.service); n.isNotEmpty() && (n.contains(q) || q.contains(n)) }
    }

    /** Только названия сервисов: так аккаунты видит ИИ (без логинов и паролей) */
    fun names(ctx: Context): JSONArray = JSONArray(all(ctx).map { it.service })
}
