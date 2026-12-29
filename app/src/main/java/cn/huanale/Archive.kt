package cn.huanale

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

fun Bill.json()=JSONObject().put("id",id).put("amount",money).put("at",time).put("p",platform)
    .put("m",merchant).put("item",product).put("method",method).put("kind",kind)
    .put("order",order).put("original",original).put("via",JSONArray(via.toList()))
    .put("score",confidence).put("category",category).put("note",note).put("edited",edited).put("reviewed",reviewed)
fun fromJson(o:JSONObject):Bill=with(o) {
    val v=getJSONArray("via")
    Bill(getLong("amount"),getLong("at"),getString("p"),getString("m"),getString("item"),
        getString("method"),getString("kind"),getString("order"),getString("original"),
        (0 until v.length()).map { v.getString(it) }.toSet(),getInt("score"),getString("category"),
        getString("note"),getString("id"),getBoolean("edited"),optBoolean("reviewed",false)).validate()
}
object Vault {
    private val magic="HNL1".toByteArray()
    private fun cipher(mode:Int,password:CharArray,salt:ByteArray,iv:ByteArray):Cipher {
        val spec=PBEKeySpec(password,salt,310000,256)
        val key=try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
            finally {spec.clearPassword()}
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,iv))
            key.fill(0)
            updateAAD(magic)
        }
    }
    fun seal(bytes:ByteArray,password:CharArray):ByteArray {
        require(password.size>=8 && bytes.size<=64*1024*1024-48)
        val rng=SecureRandom()
        val salt=ByteArray(16).also(rng::nextBytes)
        val iv=ByteArray(12).also(rng::nextBytes)
        return magic+salt+iv+cipher(Cipher.ENCRYPT_MODE,password,salt,iv).doFinal(bytes)
    }
    fun open(data:ByteArray,password:CharArray):ByteArray {
        require(data.size>=48 && data.copyOf(4).contentEquals(magic))
        return cipher(Cipher.DECRYPT_MODE,password,data.copyOfRange(4,20),data.copyOfRange(20,32))
            .doFinal(data,32,data.size-32)
    }
}
