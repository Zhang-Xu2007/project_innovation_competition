package photography.advisor.llm

import org.json.JSONArray
import org.json.JSONObject
import photography.advisor.model.*

/** Restrict the local model to the same vocabulary checked by AnalysisJsonCodec. */
internal object LocalAdvisorFormat {
    private fun text()=JSONObject().put("type","string")
    private fun choice(names:List<String>)=text().put("enum",JSONArray(names))
    private inline fun <reified T:Enum<T>> options()=choice(enumValues<T>().map { it.name })
    private fun one(item:JSONObject)=JSONObject().put("type","array").put("items",item)
        .put("minItems",1).put("maxItems",1)
    private fun obj(vararg fields:Pair<String,JSONObject>):JSONObject {
        val props=JSONObject()
        fields.forEach { (key,value) -> props.put(key,value) }
        return JSONObject().put("type","object").put("properties",props)
            .put("required",JSONArray(fields.map { it.first })).put("additionalProperties",false)
    }
    fun create():JSONObject {
        val issue=obj("category" to options<IssueCategory>(),"severity" to options<IssueSeverity>(),
            "actionType" to options<IssueActionType>(),"title" to text(),"evidence" to text(),"suggestion" to text())
        val adjust=obj("target" to options<AdjustmentTarget>(),"direction" to options<AdjustmentDirection>(),"reason" to text())
        val filter=obj("filterId" to choice(listOf("NATURAL_CLEAN","SOFT_PORTRAIT","WARM_FILM","COOL_CINEMA",
            "LANDSCAPE_VIVID","FOOD_WARM_FRESH","NIGHT_NEON_BALANCE","MINIMAL_BW")),"reason" to text())
        val schema=obj("sceneType" to options<SceneType>(),"summary" to text(),"strengths" to one(text()),
            "issues" to one(issue),"shootingSuggestions" to one(text()),"editingAdjustments" to one(adjust),
            "recommendedFilters" to one(filter))
        return JSONObject().put("type","json_schema").put("json_schema",
            JSONObject().put("name","photor_advice").put("schema",schema))
    }
}
