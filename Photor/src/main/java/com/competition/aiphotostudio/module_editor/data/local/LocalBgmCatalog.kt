package com.competition.aiphotostudio.module_editor.data.local

import com.competition.aiphotostudio.editorab.R
import android.content.Context
import android.media.MediaPlayer

data class Track(val id:String,val title:String,val mood:String,val raw:Int)
class LocalBgmCatalog:AutoCloseable {
    val tracks=listOf(
        Track("bach","巴赫 · C 大调前奏曲","极简",R.raw.bgm_bach),
        Track("joy","贝多芬 · 欢乐颂","复古",R.raw.bgm_joy),
        Track("round","法国民谣 · 雅克兄弟","轻快",R.raw.bgm_round),
        Track("dawn","小星星 · 柔音","治愈",R.raw.bgm_dawn),
        Track("walk","小星星 · 木琴","轻快",R.raw.bgm_walk),
        Track("film","小星星 · 琴盒","复古",R.raw.bgm_film),
        Track("snow","小星星 · 单音","极简",R.raw.bgm_snow))
    fun matchLocalBgm(moodTag:String)=tracks.firstOrNull { it.mood==moodTag } ?: tracks.first()
    private var player:MediaPlayer?=null
    fun play(context:Context,track:Track,onEnd:()->Unit={}):Boolean {
        close()
        return try {
            val p=MediaPlayer.create(context.applicationContext,track.raw) ?: return false
            player=p
            p.setOnCompletionListener { if(player===it) { close(); onEnd() } }
            p.setOnErrorListener { mp,_,_-> if(player===mp) { close(); onEnd() }; true }
            p.start()
            true
        } catch(e:Exception) { close(); false }
    }
    override fun close() { player?.release(); player=null }
}
