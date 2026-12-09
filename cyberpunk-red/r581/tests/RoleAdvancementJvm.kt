import org.json.JSONObject
import org.json.JSONArray

fun main() {
    var count = 0
    fun checkCase(value: Boolean, name: String) { check(value) { name }; count++ }
    val roles = CpredRoleAdvancement.roles
    for (role in roles) for (rank in 1..9) {
        val original = JSONObject().put("preserved", "yes")
        var allocation: JSONObject? = null
        when(role) {
            "solo" -> {
                original.put("combatAwareness",JSONObject().put("spotWeakness",rank))
                allocation=JSONObject().put("spotWeakness",rank+1)
            }
            "tech" -> {
                original.put("maker",JSONObject().put("field",rank).put("upgrade",rank))
                allocation=JSONObject().put("field",rank+1).put("upgrade",rank+1)
            }
            "medtech" -> {
                original.put("medicine",JSONObject().put("surgery",rank))
                allocation=JSONObject().put("surgery",rank+1)
            }
            "netrunner" -> original.put("interfaceRank",rank)
        }
        val before=original.toString()
        val result=CpredRoleAdvancement.advance(role,rank,original,allocation,"")
        checkCase(result.optBoolean("ok"),"$role $rank")
        checkCase(result.getJSONObject("state").getString("preserved")=="yes","preservation $role $rank")
        checkCase(original.toString()==before,"immutable $role $rank")
    }
    val tech=JSONObject().put("maker",JSONObject().put("field",4).put("upgrade",4))
    checkCase(!CpredRoleAdvancement.advance("tech",4,tech,JSONObject().put("field",5).put("fabrication",5),"").optBoolean("ok"),"illegal redistribution")
    val med=JSONObject().put("medicine",JSONObject().put("surgery",3).put("pharmaceuticals",1)).put("pharmaceuticalAccess",JSONArray().put("antibiotic"))
    val choice=JSONObject().put("surgery",3).put("pharmaceuticals",2)
    checkCase(!CpredRoleAdvancement.advance("medtech",4,med,choice,"antibiotic").optBoolean("ok"),"duplicate drug")
    checkCase(CpredRoleAdvancement.advance("medtech",4,med,choice,"speedheal").getJSONObject("state").getJSONArray("pharmaceuticalAccess").length()==2,"drug choice")
    checkCase(!CpredRoleAdvancement.advance("netrunner",10,JSONObject(),null,"").optBoolean("ok"),"rank cap")
    checkCase(CpredRoleAdvancement.choiceKey(JSONObject().put("a",1).put("b",2),"")==CpredRoleAdvancement.choiceKey(JSONObject().put("b",2).put("a",1),""),"stable receipt key")
    checkCase(CpredRoleAdvancement.advance("exec",4,JSONObject().put("teamMembers",JSONArray().put("existing")),null,"").getJSONObject("state").getJSONArray("teamMembers").getString(0)=="existing","preserve team")
    val original=JSONObject().put("role","netrunner").put("roleAbilityRank",4).put("roleAbilityState",JSONObject().put("interfaceRank",4)).put("roleHistory",JSONArray().put(JSONObject().put("role","netrunner").put("rank",4).put("active",true))).put("improvementPoints",200)
    for(role in roles.filter{it!="netrunner"}){
        val allocation=when(role){"solo"->JSONObject().put("spotWeakness",1);"tech"->JSONObject().put("field",1).put("upgrade",1);"medtech"->JSONObject().put("pharmaceuticals",1);else->null}
        val result=CpredRoleAdvancement.acquire(original,role,allocation,"speedheal")
        checkCase(result.optBoolean("ok"),"acquire $role")
        val c=result.getJSONObject("character")
        checkCase(c.getInt("improvementPoints")==140,"debit $role")
        checkCase(CpredRoleAdvancement.rankOf(c,"netrunner")==4 && CpredRoleAdvancement.stateOf(c,"netrunner")!!.getInt("interfaceRank")==4,"preserve old role $role")
        checkCase(CpredRoleAdvancement.acquire(c,"netrunner",null,"").optString("reason")=="ROLE_ALREADY_OWNED","duplicate $role")
        val third=roles.first{it!=role && it!="netrunner"}
        checkCase(CpredRoleAdvancement.acquire(c,third,null,"").optString("reason")=="PREVIOUS_ROLE_RANK_FOUR_REQUIRED","rank gate $role")
    }
    checkCase(original.getInt("improvementPoints")==200 && original.getJSONArray("roleHistory").length()==1,"immutable acquisition")
    println("NATIVE_ROLE_JVM_PASS $count checks")
}
