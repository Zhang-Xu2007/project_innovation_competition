package com.competition.aiphotostudio.module_editor.data.remote

/** Ollama structured output. PlanParser still checks IDs and ordering independently. */
internal object LocalOutput {
    private val text=mapOf("type" to "string")
    private fun obj(vararg fields:Pair<String,Any>)=mapOf(
        "type" to "object", "properties" to mapOf(*fields),
        "required" to fields.map { it.first }, "additionalProperties" to false)
    private fun array(item:Any,n:Int)=mapOf("type" to "array","items" to item,"minItems" to n,"maxItems" to n)
    fun format(copyOnly:Boolean,count:Int,total:Int):Map<String,Any> {
        val caption=obj("title" to text,"body" to text,"hashtags" to array(text,3))
        val schema=if(copyOnly) caption else {
            require(count in 1..total)
            val id=mapOf("type" to "string","enum" to List(total) { "p$it" })
            val slot=obj("photoId" to id,"slotIndex" to mapOf("type" to "integer"),"reason" to text)
            val rejected=obj("photoId" to id,"reason" to text)
            val mood=mapOf("type" to "string","enum" to listOf("治愈","轻快","复古","极简"))
            obj("recommendedOrder" to array(slot,count),"discarded" to array(rejected,total-count),
                "copywriting" to caption,"musicRecommendation" to obj("moodTag" to mood,"reason" to text))
        }
        return mapOf("type" to "json_schema","json_schema" to mapOf("name" to "photor","schema" to schema))
    }
}
