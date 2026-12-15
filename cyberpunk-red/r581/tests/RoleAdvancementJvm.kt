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
    count=0
    val c=JSONObject().put("improvementPoints",120).put("campaignState",JSONObject().put("campaignId","campaign-1"))
        .put("economy",JSONObject().put("eurobucks",500).put("equipmentBudget",99)).put("cash",10)
    val award=JSONObject().put("sessionId","session-1").put("campaignId","campaign-1").put("amount",40).put("rationale","Session review").put("confirmed",true)
    val credited=CpredCampaignLedger.awardSession(c,award).getJSONObject("character")
    checkCase(credited.getInt("improvementPoints")==160,"credit IP")
    checkCase(c.getInt("improvementPoints")==120,"immutable IP")
    checkCase(CpredCampaignLedger.awardSession(credited,award).optBoolean("replayed"),"replay IP")
    checkCase(!CpredCampaignLedger.awardSession(credited,JSONObject(award.toString()).put("amount",60)).optBoolean("ok"),"conflicting IP")
    checkCase(!CpredCampaignLedger.awardSession(c,JSONObject(award.toString()).put("confirmed",false)).optBoolean("ok"),"confirmation")
    checkCase(!CpredCampaignLedger.awardSession(c,JSONObject(award.toString()).put("campaignId","other")).optBoolean("ok"),"campaign scope")
    checkCase(!CpredCampaignLedger.sameProgression(c,credited),"block untyped credit")
    checkCase(CpredCampaignLedger.sameProgression(credited,JSONObject(credited.toString())),"preserve receipt")
    val wallet=CpredCampaignLedger.creditWallet(c,500).getJSONObject("character")
    checkCase(wallet.getInt("cash")==1000 && wallet.getInt("eurobucks")==1000 && wallet.getJSONObject("economy").getInt("eurobucks")==1000,"wallet aliases")
    checkCase(wallet.getJSONObject("economy").getInt("equipmentBudget")==99,"budget preserved")
    checkCase(!CpredCampaignLedger.creditWallet(c,Int.MAX_VALUE).optBoolean("ok"),"overflow")
    println("NATIVE_CAMPAIGN_LEDGER_PASS $count checks")
    count=0
    checkCase(CpredNetStateGuard.validBudget(0,0,3,false,true),"disconnect zero budget")
    checkCase(!CpredNetStateGuard.validBudget(1,3,3,false,true),"disconnect residual budget")
    checkCase(!CpredNetStateGuard.validBudget(0,0,3,false,false),"connected zero budget")
    checkCase(CpredNetStateGuard.validBudget(3,4,3,true,false),"Sixgun extra")
    checkCase(!CpredNetStateGuard.validBudget(3,4,3,false,false),"unearned extra")
    checkCase(CpredNetStateGuard.validTurn(2,3,2,3),"next turn")
    checkCase(!CpredNetStateGuard.validTurn(2,4,2,4),"skipped turn")
    checkCase(!CpredNetStateGuard.validTurn(2,3,1,3),"forged turn")
    println("NATIVE_NET_STATE_PASS $count checks")
    count=0
    val pack=JSONObject().put("id","test-ammo").put("price",10).put("quantity",10).put("category","ammo")
    val trader=JSONObject().put("economy",JSONObject().put("eurobucks",100).put("equipmentBudget",20)).put("inventory",JSONArray())
    val bought=CpredCampaignLedger.trade(trader,pack,"PURCHASE",2,false)
    checkCase(bought.optBoolean("ok"),"budget purchase")
    val afterBuy=bought.getJSONObject("character")
    checkCase(afterBuy.getJSONArray("inventory").getJSONObject(0).getInt("quantity")==20,"bundle quantity")
    checkCase(afterBuy.getJSONObject("economy").getInt("equipmentBudget")==0 && afterBuy.getInt("cash")==100,"budget not cash")
    val added=CpredCampaignLedger.trade(afterBuy,pack,"PURCHASE",1,true).getJSONObject("character")
    checkCase(added.getJSONArray("inventory").getJSONObject(0).getInt("quantity")==30 && added.getInt("cash")==90,"cash purchase stack")
    val sold=CpredCampaignLedger.trade(added,pack,"SALE",2,true).getJSONObject("character")
    checkCase(sold.getInt("cash")==110 && sold.getJSONArray("inventory").getJSONObject(0).getInt("quantity")==10,"full market price and bundle sale")
    checkCase(!CpredCampaignLedger.trade(sold,pack,"SALE",2,true).optBoolean("ok"),"no phantom sale")
    checkCase(!CpredCampaignLedger.trade(afterBuy,pack,"PURCHASE",1,false).optBoolean("ok"),"market gate")
    checkCase(trader.getJSONArray("inventory").length()==0,"immutable input")
    val protected=JSONObject(sold.toString());protected.getJSONArray("inventory").getJSONObject(0).put("equipped",true)
    checkCase(!CpredCampaignLedger.trade(protected,pack,"SALE",1,true).optBoolean("ok"),"equipped item")
    checkCase(!CpredCampaignLedger.trade(trader,JSONObject(pack.toString()).put("quantity",Int.MAX_VALUE),"PURCHASE",2,true).optBoolean("ok"),"bundle overflow")
    println("NATIVE_TRADE_PASS $count checks")
}
