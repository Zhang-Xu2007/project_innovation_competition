package com.competition.aiphotostudio.module_editor.demo

import com.competition.aiphotostudio.module_editor.model.*

fun sample(i:Int)=Photo("sample-$i",date="2026.10.18",location="杭州 · 西湖",sample=i)
fun album()=Project(title="秋日西湖漫步",photos=(0..9).map(::sample))

internal val coastPhotos = run {
    listOf(com.competition.aiphotostudio.editorab.R.drawable.beach,com.competition.aiphotostudio.editorab.R.drawable.table,com.competition.aiphotostudio.editorab.R.drawable.coast,com.competition.aiphotostudio.editorab.R.drawable.waves,com.competition.aiphotostudio.editorab.R.drawable.dusk,com.competition.aiphotostudio.editorab.R.drawable.city)
}
internal fun coastSample(index:Int)=Photo("coast-$index",sample=100+index)
internal fun coastAlbum()=Project(title="海岸漫游",photos=coastPhotos.indices.map(::coastSample))
