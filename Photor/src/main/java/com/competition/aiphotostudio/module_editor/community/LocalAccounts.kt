package com.competition.aiphotostudio.module_editor.community

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class Person(val account:String,val name:String,val state:String)
class SocialError(message:String):Exception(message)

internal class LocalAccounts(context:Context) {
    private val prefs=context.getSharedPreferences("local_profiles",0)
    private fun hash(password:String,id:String):String {
        val spec=PBEKeySpec(password.toCharArray(),id.toByteArray(),210000,256)
        return try { Base64.encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded,Base64.NO_WRAP) }
        finally {spec.clearPassword()}
    }
    val ids get()=prefs.getStringSet("ids",emptySet()).orEmpty()
    fun name(id:String)=prefs.getString("name$id","")!!
    fun auth(register:Boolean,value:String,pwd:String):String {
        if(register){
            var id:String
            do { id="L"+SecureRandom().nextInt(90000000).plus(10000000) } while(id in ids)
            check(prefs.edit().putString("name$id",value).putString("pwd$id",hash(pwd,id)).putStringSet("ids",ids+id).commit())
            return id
        }
        val id=value.uppercase()
        if(id !in ids || !MessageDigest.isEqual(hash(pwd,id).toByteArray(),prefs.getString("pwd$id","")!!.toByteArray()))
            throw SocialError("账号 ID 或密码不正确")
        return id
    }
    private fun links(u:String)=prefs.getStringSet("links$u",emptySet()).orEmpty()
    fun friends(a:String,b:String)=b in links(a) && a in links(b)
    fun people(u:String,op:String,target:String):List<Person>{
        val v=target.uppercase()
        if(op!="contacts"){
            if(v==u || v !in ids)throw SocialError("请使用其他本机账号的 ID")
            if(op=="remove") prefs.edit().putStringSet("links$u",links(u)-v).putStringSet("links$v",links(v)-u).commit()
            else prefs.edit().putStringSet("links$u",links(u)+v).commit()
        }
        return ids.filter { it in links(u) || u in links(it) }.map {
            Person(it,name(it),when{friends(u,it)->"好友";it in links(u)->"已申请";else->"待接受"})
        }
    }
    fun marked(u:String,id:Long,op:String)=prefs.getBoolean("$u:$id:$op",false)
    fun change(u:String,id:Long,op:String){
        prefs.edit().putBoolean("$u:$id:$op",!marked(u,id,op)).commit()
    }
}
