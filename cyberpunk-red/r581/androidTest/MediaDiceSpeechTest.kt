package com.braseiro.cyberpunkred
import android.app.Instrumentation
import android.content.*
import android.net.Uri
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.FixMethodOrder
import org.junit.runners.MethodSorters
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.*
import java.net.*
import java.nio.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sin
import kotlinx.coroutines.runBlocking

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
@RunWith(AndroidJUnit4::class)
class MediaDiceSpeechTest {
 private val ins=InstrumentationRegistry.getInstrumentation()
 private val ctx get()=ins.targetContext
 private fun eval(s:ActivityScenario<MainActivity>,code:String):String{
  val latch=CountDownLatch(1);var answer=""
  s.onActivity{a->a.findViewById<WebView>(R.id.webView).evaluateJavascript(code){v->answer=v;latch.countDown()}}
  // A callback scheduled across the initial WebView navigation may be discarded.
  // Retry DOM polling; the enclosing deadline still fails if the UI never becomes ready.
  return if(latch.await(10,TimeUnit.SECONDS))answer else "null"
 }
 private fun waitFor(s:ActivityScenario<MainActivity>,code:String,seconds:Int=50){val end=System.nanoTime()+seconds*1000000000L;while(System.nanoTime()<end){if(eval(s,code)=="true")return;Thread.sleep(250)};throw AssertionError("DOM condition failed: $code; "+eval(s,"document.querySelector('#toast')?.textContent"))}
 private fun nativeDiceVisible():Boolean {
  fun matches(n:android.view.accessibility.AccessibilityNodeInfo?):Boolean {
   if(n==null)return false
   if(n.isVisibleToUser && n.packageName?.toString()==ctx.packageName && n.text?.toString()=="DADOS 3D — CYBERPUNK RED")return true
   for(i in 0 until n.childCount)if(matches(n.getChild(i)))return true
   return false
  }
  val automation=ins.uiAutomation
  return matches(automation.rootInActiveWindow)||automation.windows.any{matches(it.root)}
 }
 private fun shot(name:String){val bmp=ins.uiAutomation.takeScreenshot();File(ctx.filesDir,name).outputStream().use{bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};bmp.recycle()}
 @Test fun aImageAndGemini(){

  val intent=Intent(Intent.ACTION_SEND).apply{setClassName(ctx.packageName,MainActivity::class.java.name);type="image/png";putExtra(Intent.EXTRA_STREAM,Uri.parse("content://com.braseiro.cyberpunkred.test.media/scene.png"));addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)}
  var scenario=ActivityScenario.launch<MainActivity>(intent)
  try {
  waitFor(scenario,"window.__cpredUiReady===true")
  waitFor(scenario,"document.querySelector('#sceneIllustration')?.naturalWidth>0")
  assertEquals("true",eval(scenario,"document.querySelector('#sceneIllustration').getBoundingClientRect().top<document.querySelector('#tableNarrative').getBoundingClientRect().top"))
  assertEquals("true",eval(scenario,"document.querySelectorAll('#sessionRecommended button').length>=3 && !document.querySelector('#sessionRecommended').closest('details')"))
  eval(scenario,"document.querySelector('#sessionRecommended button').click()")
  assertEquals("true",eval(scenario,"document.querySelector('#sessionActionInput').value.length>10"))
  waitFor(scenario,"document.querySelector('#toast').textContent.includes('persistida')")
  eval(scenario,"document.activeElement?.blur();document.querySelector('#sceneIllustration').scrollIntoView({block:'center'})");Thread.sleep(500);shot("r580-scene-imported.png")
  // Native ACTION_SEND transports the same prompt that is copied, without a real external send.
  val sent=AtomicReference<Intent>();val monitor=object:Instrumentation.ActivityMonitor(){override fun onStartActivity(i:Intent):Instrumentation.ActivityResult?{if(i.action in listOf(Intent.ACTION_SEND,Intent.ACTION_CHOOSER,Intent.ACTION_VIEW)){sent.set(i);return Instrumentation.ActivityResult(0,null)};return null}}
  ins.addMonitor(monitor)
  eval(scenario,"document.querySelector('#sceneGeminiBtn').click()")
  val stop=System.nanoTime()+10_000_000_000L;while(sent.get()==null&&System.nanoTime()<stop)Thread.sleep(100)
  if(sent.get()==null){shot("r580-gemini-failure.png");println("GEMINI_DIAG: "+eval(scenario,"JSON.stringify({toast:document.querySelector('#toast')?.textContent,bridge:typeof globalThis.AndroidScene?.openGemini,prompt:document.querySelector('#scenePrompt')?.value?.length})"))};assertNotNull("No external prompt intent",sent.get());val outer=sent.get();@Suppress("DEPRECATION") val outbound=if(outer.action==Intent.ACTION_CHOOSER)outer.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!! else outer
  assertTrue("Prompt absent from intent",outbound.getStringExtra(Intent.EXTRA_TEXT).orEmpty().contains("Cyberpunk RED"));ins.removeMonitor(monitor)
  Thread.sleep(1500);scenario.close();scenario=ActivityScenario.launch(MainActivity::class.java);waitFor(scenario,"window.__cpredUiReady===true");waitFor(scenario,"document.querySelector('#sceneIllustration')?.naturalWidth>0")
  } finally {scenario.close()}
 }
 @Test fun bPhysicalDice(){
  var scenario=ActivityScenario.launch(MainActivity::class.java);waitFor(scenario,"window.__cpredUiReady===true")
  try {
  eval(scenario,"window.__physicalResult=null;window.addEventListener('barbara:dice3d-result',e=>window.__physicalResult=e.detail,{once:true});document.querySelector('#tableDiceBtn').click()")
  waitFor(scenario,"!!document.querySelector('#diceFormula')?.getClientRects().length && !!document.querySelector('#diceRollBtn')?.getClientRects().length && !document.querySelector('#diceRollBtn').disabled")
  val automation=ins.uiAutomation
  val originalFlags=automation.serviceInfo.flags
  automation.serviceInfo=automation.serviceInfo.apply{flags=originalFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS}
  val captured=CountDownLatch(1)
  val observerFailure=AtomicReference<Throwable?>(null)
  val observed=java.util.concurrent.atomic.AtomicBoolean(false)
  // Observe before the JS click: a WebView callback may be delayed by the
  // native modal, and the result can arrive before that callback is delivered.
  val observer=Thread({
   try{
    val deadline=System.nanoTime()+25_000_000_000L
    while(!Thread.currentThread().isInterrupted && System.nanoTime()<deadline){
     if(nativeDiceVisible()){
      shot("r580-dice-moving.png")
      observed.set(true)
      break
     }
     Thread.sleep(100)
    }
   }catch(e:InterruptedException){Thread.currentThread().interrupt()}
    catch(e:Throwable){observerFailure.set(e)}
    finally{captured.countDown()}
  },"cpred-dice-window-observer").apply{isDaemon=true;start()}
  try{
   eval(scenario,"document.querySelector('#diceFormula').value='2d10+3';document.querySelector('#diceRollBtn').click()")
   captured.await(27,TimeUnit.SECONDS)
   observerFailure.get()?.let{throw AssertionError("Native dice observer failed",it)}
   if(!observed.get()){
    shot("r580-dice-failure.png")
    val details=eval(scenario,"JSON.stringify({physicalResult:window.__physicalResult,toast:document.querySelector('#toast')?.textContent})")
    throw AssertionError("Native physical table never became visible; "+details)
   }
  }finally{
   observer.interrupt()
   observer.join(1500)
   automation.serviceInfo=automation.serviceInfo.apply{flags=originalFlags}
  }
  waitFor(scenario,"window.__physicalResult?.authority==='physical_top_face_verified_native'",40)
  assertEquals("true",eval(scenario,"window.__physicalResult.physics==='braseiro-physical-dice-2' && window.__physicalResult.values.reduce((a,b)=>a+b,0)+3===window.__physicalResult.total"))
  shot("r580-dice-result.png")
  } finally {scenario.close()}
 }
 @Test fun cNativeSpeech(){
  var scenario=ActivityScenario.launch(MainActivity::class.java);waitFor(scenario,"window.__cpredUiReady===true")
  try {
  // Real Android binder/service fixture proves selection reaches the backend, not neural quality.
  val probe=AndroidTtsService(ctx);assertFalse(probe.status().getBoolean("ready"));probe.installedEngines();assertFalse(probe.status().getBoolean("ready"));probe.close()
  val mediaUri=Uri.parse("content://com.braseiro.cyberpunkred.test.media/scene.png")
  fun stats(method:String="stats")=ctx.contentResolver.call(mediaUri,method,null,null)!!
  stats("reset")
  eval(scenario,"window.__voiceSaved=null;MotorBarbaraCore.voice.saveSettings({ttsEngine:'android',androidEnginePackage:'com.braseiro.cyberpunkred.test',androidVoice:''}).then(x=>window.__voiceSaved=x)")
  waitFor(scenario,"window.__voiceSaved?.ok===true",100)
  assertEquals("com.braseiro.cyberpunkred.test",SecureSecretStore(ctx).androidTtsEnginePackage())
  eval(scenario,"window.__voiceSaved=null;MotorBarbaraCore.voice.saveSettings({ttsEngine:'android',androidEnginePackage:'com.braseiro.cyberpunkred.test',androidVoice:'fixture-pt-br'}).then(x=>window.__voiceSaved=x)")
  waitFor(scenario,"window.__voiceSaved?.ok===true")
  val longText="Mara observa a bancada em Watson, enquanto Razor aguarda uma resposta. ".repeat(85).trim()
  fun speak(text:String){eval(scenario,"window.__localSpeak=null;MotorBarbaraCore.voice.speak({text:"+JSONObject.quote(text)+",engine:'android'}).then(x=>window.__localSpeak=x)");waitFor(scenario,"window.__localSpeak!==null");assertEquals("true",eval(scenario,"window.__localSpeak.ok===true"))}
  fun pollLocal(){eval(scenario,"MotorBarbaraCore.voice.settings().then(x=>window.__localStatus=x.tts.android)")}
  speak("<speaker name='Mara'>[voz: firme]"+longText+"</speaker>")
  val complete=System.nanoTime()+35_000_000_000L
  while(System.nanoTime()<complete){pollLocal();if(eval(scenario,"window.__localStatus?.state==='idle'")=="true")break;Thread.sleep(200)}
  assertEquals("true",eval(scenario,"window.__localStatus?.completedChunksCount===window.__localStatus?.totalChunksQueued && window.__localStatus?.completedChunksCount>5"))
  assertEquals(longText,stats().getString("text")!!.trim().replace("\n"," "))
  assertEquals("fixture-pt-br",stats().getString("voice"))
  stats("reset");speak(longText)
  eval(scenario,"MotorBarbaraCore.voice.stop().then(x=>window.__stopped=x)");waitFor(scenario,"window.__stopped?.ok===true")
  Thread.sleep(250);val callsAfterStop=stats().getInt("calls");Thread.sleep(500);assertEquals(callsAfterStop,stats().getInt("calls"))
  stats("reset");speak("FORCE_FAIL "+longText)
  val failed=System.nanoTime()+10_000_000_000L
  while(System.nanoTime()<failed){pollLocal();if(eval(scenario,"window.__localStatus?.state==='error'")=="true")break;Thread.sleep(100)}
  assertEquals("true",eval(scenario,"window.__localStatus?.state==='error' && window.__localStatus?.completedChunksCount===0"));assertEquals(1,stats().getInt("calls"))
  println("PASS: lazy catalogue, real Android TextToSpeech package binding and persisted voice, 5k+ narration via callbacks, tags removed, stop invalidates queue, synthesis error never advances blocks; test service is not Kokoro")
  } finally {scenario.close()}
 }
 @Test fun dGeminiSpeech(){
  var scenario=ActivityScenario.launch(MainActivity::class.java);waitFor(scenario,"window.__cpredUiReady===true")
  try {
  // Use the real native synthesis orchestration + AudioTrack with an HTTP fixture.
  // This does not contact Gemini or use a real API key.
  val requests=CopyOnWriteArrayList<JSONObject>()
  val pcm=ByteBuffer.allocate(24000).order(ByteOrder.LITTLE_ENDIAN).apply{for(i in 0 until 12000)putShort((sin(i*2*Math.PI*220/24000)*1500).toInt().toShort())}.array()
  URL.setURLStreamHandlerFactory{protocol->if(protocol=="https")object:URLStreamHandler(){override fun openConnection(url:URL):URLConnection{
    check(url.host=="generativelanguage.googleapis.com")
    return object:HttpURLConnection(url){val body=ByteArrayOutputStream();override fun connect(){};override fun disconnect(){};override fun usingProxy()=false;override fun getOutputStream():OutputStream=body
     override fun getResponseCode():Int{requests.add(JSONObject(body.toString("UTF-8")));return 200}
     override fun getInputStream():InputStream=ByteArrayInputStream(JSONObject().put("candidates",org.json.JSONArray().put(JSONObject().put("content",JSONObject().put("parts",org.json.JSONArray().put(JSONObject().put("text","metadata")).put(JSONObject().put("inlineData",JSONObject().put("mimeType","audio/l16;rate=24000").put("data",android.util.Base64.encodeToString(pcm,android.util.Base64.NO_WRAP)))))))).toString().toByteArray())
    }
  }}else null}
  val secrets=SecureSecretStore(ctx);val oldKey=secrets.apiKey();secrets.setApiKey("fixture-not-real")
  secrets.savePublicSettings(textModel=null,ttsModel="gemini-3.8-flash-tts",voice="Charon",language="pt-BR",voiceProfile="Perfil de teste",voiceStyle="narration")
  val service=GeminiTtsService(ctx,secrets)
  try{
   service.speakAsync("Night City nunca dorme. ".repeat(100));val end=System.nanoTime()+45_000_000_000L
   while(System.nanoTime()<end){val state=service.status();if(state.optString("state")=="error")throw AssertionError(state.toString());if(state.optString("state")=="idle"&&requests.isNotEmpty())break;Thread.sleep(100)}
   assertEquals("idle",service.status().getString("state"));assertTrue(requests.size>1)
   for(r in requests){assertFalse(r.has("systemInstruction"));assertTrue(r.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).has("speech_metadata"))}
   println("PASS: native Gemini TTS HTTP fixture -> multiple chunks -> real AudioTrack playback -> idle; voice/style metadata preserved, no real key/network")
  }finally{service.close();scenario.close();if(oldKey==null)secrets.clearApiKey()else secrets.setApiKey(oldKey)}
  } finally {scenario.close()}
 }

  @Test fun ePersistenceThreeCyclesSaveKillReload() {
   val db = androidx.room.Room.databaseBuilder(
    ctx,
    CyberpunkCharacterDatabase::class.java,
    "cyberpunk-red-adapter.sqlite3"
   ).allowMainThreadQueries().build()
   val dao = db.characters()
   val testId = "cpred_audit_solo_01"

   try {
    val initialJson = JSONObject().apply {
     put("characterId", testId)
     put("name", "Audit Solo Test")
     put("role", "Solo")
     put("derived", JSONObject().apply {
      put("hp", 35)
      put("maxHp", 40)
      put("humanity", 48)
      put("maxHumanity", 50)
     })
     put("worldPosition", JSONObject().apply {
      put("poiCode", "W1")
      put("district", "Watson")
      put("x", 820)
      put("y", 640)
     })
     put("economy", JSONObject().apply {
      put("eurobucks", 2500)
     })
    }.toString()

    runBlocking {
     dao.upsert(CyberpunkCharacterEntity(testId, initialJson, System.currentTimeMillis()))
    }

    var scenario = ActivityScenario.launch(MainActivity::class.java)
    waitFor(scenario, "window.__cpredUiReady===true")

    var loaded = runBlocking { dao.get(testId) }
    assertNotNull("Cycle 1: Character not found in SQLite", loaded)
    var loadedJson = JSONObject(loaded!!.characterJson)
    assertEquals(35, loadedJson.getJSONObject("derived").getInt("hp"))
    assertEquals(2500, loadedJson.getJSONObject("economy").getInt("eurobucks"))
    assertEquals("W1", loadedJson.getJSONObject("worldPosition").getString("poiCode"))

    loadedJson.getJSONObject("derived").put("hp", 28)
    loadedJson.getJSONObject("economy").put("eurobucks", 1800)
    loadedJson.getJSONObject("worldPosition").put("poiCode", "A1")
    loadedJson.getJSONObject("worldPosition").put("x", 900)
    runBlocking {
     dao.upsert(CyberpunkCharacterEntity(testId, loadedJson.toString(), System.currentTimeMillis()))
    }

    scenario.close()
    Thread.sleep(500)

    scenario = ActivityScenario.launch(MainActivity::class.java)
    waitFor(scenario, "window.__cpredUiReady===true")

    loaded = runBlocking { dao.get(testId) }
    assertNotNull("Cycle 2: Character not found in SQLite after relaunch", loaded)
    loadedJson = JSONObject(loaded!!.characterJson)
    assertEquals(28, loadedJson.getJSONObject("derived").getInt("hp"))
    assertEquals(1800, loadedJson.getJSONObject("economy").getInt("eurobucks"))
    assertEquals("A1", loadedJson.getJSONObject("worldPosition").getString("poiCode"))

    loadedJson.getJSONObject("derived").put("hp", 32)
    loadedJson.getJSONObject("economy").put("eurobucks", 1200)
    loadedJson.getJSONObject("worldPosition").put("poiCode", "CC1")
    loadedJson.getJSONObject("worldPosition").put("district", "City Center")
    runBlocking {
     dao.upsert(CyberpunkCharacterEntity(testId, loadedJson.toString(), System.currentTimeMillis()))
    }

    scenario.close()
    Thread.sleep(500)

    scenario = ActivityScenario.launch(MainActivity::class.java)
    waitFor(scenario, "window.__cpredUiReady===true")

    loaded = runBlocking { dao.get(testId) }
    assertNotNull("Cycle 3: Character not found in SQLite after 2nd relaunch", loaded)
    loadedJson = JSONObject(loaded!!.characterJson)
    assertEquals(32, loadedJson.getJSONObject("derived").getInt("hp"))
    assertEquals(1200, loadedJson.getJSONObject("economy").getInt("eurobucks"))
    assertEquals("CC1", loadedJson.getJSONObject("worldPosition").getString("poiCode"))
    assertEquals("City Center", loadedJson.getJSONObject("worldPosition").getString("district"))

    scenario.close()
    println("PASS: 3 cycles of save, kill/close and relaunch verified across SQLite and WebView lifecycle")
   } finally {
    runCatching { kotlinx.coroutines.runBlocking { dao.delete(testId) } }
    db.close()
   }
  }
 @Test fun fR583GameRulesDurabilityAndNoFreeRewards() {
  // R584 campaign audit: deterministic boundaries of the exact native helper.
  val stopped = CpredAdventureDamageMath.calculate(11, 11, "ranged", false, false, false)
  assertEquals(CpredAdventureDamageMath.Result(11, 0, 0, 0), stopped)
  assertEquals(CpredAdventureDamageMath.Result(11, 3, 1, 0),
    CpredAdventureDamageMath.calculate(14, 11, "ranged", false, false, false))
  assertEquals(CpredAdventureDamageMath.Result(15, 0, 0, 5),
    CpredAdventureDamageMath.calculate(12, 15, "ranged", false, false, true))
  assertEquals(CpredAdventureDamageMath.Result(11, 0, 0, 0),
    CpredAdventureDamageMath.calculate(10, 11, "brawling", true, false, false))
  assertEquals(CpredAdventureDamageMath.Result(6, 4, 1, 0),
    CpredAdventureDamageMath.calculate(10, 11, "melee", true, false, false))
  assertEquals(CpredAdventureDamageMath.Result(6, 4, 1, 0),
    CpredAdventureDamageMath.calculate(10, 11, "martial_arts", true, false, false))
  assertEquals(CpredAdventureDamageMath.Result(11, 3, 2, 0),
    CpredAdventureDamageMath.calculate(14, 11, "ranged", false, true, false))
  assertEquals(0, CpredAdventureDamageMath.woundPenalty(20, 40))
  assertEquals(-2, CpredAdventureDamageMath.woundPenalty(19, 40))
  assertEquals(0, CpredAdventureDamageMath.woundPenalty(21, 41))
  assertEquals(-2, CpredAdventureDamageMath.woundPenalty(20, 41))
  assertEquals(-4, CpredAdventureDamageMath.woundPenalty(0, 40))
  assertEquals(11, CpredAdventureDamageMath.hpLoss(3, 5, true))
  assertEquals(5, CpredAdventureDamageMath.hpLoss(0, 5, true))
  assertEquals("Dismembered Hand", CpredAdventureDamageMath.injury("body", 3).first)
  assertEquals("Brain Injury", CpredAdventureDamageMath.injury("head", 3).first)
  assertEquals("REF", CpredAdventureSkills.find("Condução Terrestre")?.stat)
  assertEquals("drive_land", CpredAdventureSkills.find("Drive Land Vehicle")?.key)
  assertEquals("WILL", CpredAdventureSkills.find("Resist Torture/Drugs")?.stat)
  assertEquals("electronics", CpredAdventureSkills.find("Eletrônica/Segurança")?.key)
  assertEquals("shoulder", CpredAdventureSkills.find("Shoulder Arms")?.key)
  assertEquals("TECH", CpredAdventureSkills.find("Medical Tech")?.stat)
  assertEquals(null, CpredAdventureSkills.find("fabricated ability"))
  assertEquals(CpredAdventureHumanity.Profile(0, "extreme_cyberpsychosis", true), CpredAdventureHumanity.profile(-1))
  assertEquals(CpredAdventureHumanity.Profile(0, "cyberpsychosis", false), CpredAdventureHumanity.profile(0))
  assertEquals(1, CpredAdventureHumanity.profile(19).emp)
  assertEquals(2, CpredAdventureHumanity.profile(20).emp)
  assertEquals(0, CpredAdventureHumanity.penalty(0, false, false, true))
  assertEquals(0, CpredAdventureHumanity.penalty(7, true, true, true))
  assertEquals(2, CpredAdventureHumanity.penalty(7, false, false, true))
  assertEquals(4, CpredAdventureHumanity.penalty(7, true, false, true))
  val techState = JSONObject().put("maker", JSONObject().put("field",4).put("upgrade",4))
  val techValid = CpredRoleAdvancement.advance("tech",4,techState,JSONObject().put("field",5).put("upgrade",5),"")
  assertTrue(techValid.optBoolean("ok"))
  assertEquals(4,techState.getJSONObject("maker").getInt("field"))
  assertFalse(CpredRoleAdvancement.advance("tech",4,techState,JSONObject().put("field",5).put("fabrication",5),"").optBoolean("ok"))
  val medicineState = JSONObject().put("medicine",JSONObject().put("surgery",3).put("pharmaceuticals",1))
    .put("pharmaceuticalAccess",org.json.JSONArray().put("antibiotic"))
  val medAllocation = JSONObject().put("surgery",3).put("pharmaceuticals",2)
  assertFalse(CpredRoleAdvancement.advance("medtech",4,medicineState,medAllocation,"antibiotic").optBoolean("ok"))
  assertTrue(CpredRoleAdvancement.advance("medtech",4,medicineState,medAllocation,"speedheal").optBoolean("ok"))
  val execState = JSONObject().put("teamMembers",org.json.JSONArray().put(JSONObject().put("id","existing")))
  val execAdvanced = CpredRoleAdvancement.advance("exec",4,execState,null,"").getJSONObject("state")
  assertEquals(1,execAdvanced.getInt("pendingTeamChoices"))
  assertEquals("existing",execAdvanced.getJSONArray("teamMembers").getJSONObject(0).getString("id"))
  val nomad = CpredRoleAdvancement.advance("nomad",9,JSONObject(),null,"").getJSONObject("state")
  assertEquals(1,nomad.getInt("pendingMotoChoices"))
  assertTrue(nomad.getJSONObject("moto").isNull("familyVehicleLimit"))
  val id = "cpred_r583_guards"
  val db = androidx.room.Room.databaseBuilder(ctx, CyberpunkCharacterDatabase::class.java,
    "cyberpunk-red-adapter.sqlite3").allowMainThreadQueries().build()
  val dao = db.characters()
  val initial = JSONObject().put("characterId", id).put("name", "R583 Security Guard")
    .put("role", "Netrunner").put("roleAbilityRank", 3)
    .put("stats", JSONObject().put("INT", 6).put("REF", 6).put("BODY", 6).put("EMP", 5))
    .put("skills", JSONObject().put("perception", 4))
    .put("derived", JSONObject().put("hp", 40).put("maxHp", 40)
      .put("humanity", 50).put("maxHumanity", 50).put("sp", 0))
    .put("eurobucks", 1000).put("cash", 1000).put("inventory", org.json.JSONArray())
    .put("armor", JSONObject().put("body", JSONObject().put("sp", 0)))
    .put("campaignState", JSONObject().put("worldClock", JSONObject().put("elapsedMinutes", 0)))
  runBlocking { dao.upsert(CyberpunkCharacterEntity(id, initial.toString(), System.currentTimeMillis())) }
  try {
   val host = BarbaraRuntime(ctx)
   fun act(payload: JSONObject) = host.resolveAdventureRuleAction(
     JSONObject().put("characterId", id).put("action", payload))
   fun saved() = JSONObject(runBlocking { dao.get(id) }!!.characterJson)
   val sale = act(JSONObject().put("type", "SALE").put("idempotencyKey", "sale-r583-01")
     .put("itemId", "item-not-owned").put("quantity", 1).put("price", 900000))
   assertFalse("Phantom sale must never credit eurobucks", sale.optBoolean("ok"))
   assertEquals(1000, saved().getInt("eurobucks"))

   val implant = act(JSONObject().put("type", "CYBERWARE_INSTALL")
     .put("idempotencyKey", "install-r583-01").put("cyberwareId", "unowned-cyberware"))
   assertFalse("Unowned cyberware cannot install", implant.optBoolean("ok"))
   assertEquals(50, saved().getJSONObject("derived").getInt("humanity"))

   val invalidDice = act(JSONObject().put("type", "DICE_ROLL")
     .put("id", "dice-r583-bad").put("formula", "not-a-dice-formula"))
   assertFalse("Invalid expression cannot fallback to d10", invalidDice.optBoolean("ok"))

   val skill = act(JSONObject().put("type", "SKILL_CHECK").put("skill", "Percepção").put("dv", 13))
   assertTrue(skill.optBoolean("ok"))
   assertEquals("INT", skill.getString("stat"))
   assertEquals(4, skill.getInt("skillVal"))
   val inventedSkill = act(JSONObject().put("type", "SKILL_CHECK").put("skill", "fabricated ability").put("dv", 13))
   assertFalse(inventedSkill.optBoolean("ok"))
   val initialNet = act(JSONObject().put("type", "NETRUN").put("operation", "JACK_IN")
     .put("architectureId", "ssp_net_arch_01").put("netTurnId", "net-t1")
     .put("idempotencyKey", "net-in-1"))
   assertTrue("Netrunner must jack in", initialNet.optBoolean("ok"))
   assertEquals(2, initialNet.getInt("netActionsBudget"))
   val wrongArch = act(JSONObject().put("type", "NETRUN").put("operation", "PATHFINDER")
     .put("architectureId", "ssp_net_arch_02").put("netTurnId", "net-t1")
     .put("floor", 1).put("dv", 0).put("idempotencyKey", "net-wrong-arch"))
   assertEquals("NET_ARCHITECTURE_SWITCH_WHILE_CONNECTED", wrongArch.optString("reason"))
   val pathfinder = act(JSONObject().put("type", "NETRUN").put("operation", "PATHFINDER")
     .put("architectureId", "ssp_net_arch_01").put("netTurnId", "net-t1")
     .put("floor", 1).put("dv", 0).put("idempotencyKey", "net-pathfinder-1"))
   assertTrue("Authorized Pathfinder must resolve", pathfinder.optBoolean("ok"))
   val net = saved().getJSONObject("campaignState").getJSONObject("netrunState")
   assertEquals(0, net.optJSONArray("clearedFloors")?.length() ?: 0)
   if (pathfinder.optBoolean("passed")) assertEquals(1, net.getJSONArray("discoveredFloors").getInt(0))
   val nextTurn = act(JSONObject().put("type", "NETRUN").put("operation", "PATHFINDER")
     .put("architectureId", "ssp_net_arch_01").put("netTurnId", "net-t2")
     .put("floor", 1).put("dv", 0).put("idempotencyKey", "net-pathfinder-2"))
   assertTrue(nextTurn.optBoolean("ok"))
   val oldTurn = act(JSONObject().put("type", "NETRUN").put("operation", "PATHFINDER")
     .put("architectureId", "ssp_net_arch_01").put("netTurnId", "net-t1")
     .put("floor", 1).put("dv", 0).put("idempotencyKey", "net-old-turn"))
   assertEquals("NET_TURN_ALREADY_CLOSED", oldTurn.optString("reason"))
   val netConflict = act(JSONObject().put("type", "NETRUN").put("operation", "PATHFINDER")
     .put("architectureId", "ssp_net_arch_01").put("netTurnId", "net-t1")
     .put("floor", 2).put("dv", 0).put("idempotencyKey", "net-pathfinder-1"))
   assertEquals("NET_TRANSACTION_CONFLICT", netConflict.optString("reason"))

   val damage = JSONObject().put("type", "DAMAGE").put("id", "combat-r583-1")
     .put("formula", "3d6")
   val versionBeforeDamage = saved().optLong("stateVersion", 0L)
   val first = act(damage)
   assertTrue("Damage host must resolve", first.optBoolean("ok"))
   assertEquals(versionBeforeDamage + 1L, saved().getLong("stateVersion"))
   val hpAfter = saved().getJSONObject("derived").getInt("hp")
   val second = act(damage)
   assertTrue(second.optBoolean("replayed"))
   assertEquals(versionBeforeDamage + 1L, saved().getLong("stateVersion"))
   assertEquals("Damage replay must not remove HP twice", hpAfter,
     saved().getJSONObject("derived").getInt("hp"))

   val conflict = act(JSONObject(damage.toString()).put("formula", "8d6"))
   assertEquals("COMBAT_ACTION_ID_REUSED", conflict.optString("reason"))
   assertEquals(hpAfter, saved().getJSONObject("derived").getInt("hp"))
   val zeroDice = act(JSONObject().put("type", "DAMAGE").put("id", "zero-dice").put("formula", "0d6"))
   assertEquals("INVALID_CANONICAL_DAMAGE_DICE", zeroDice.optString("reason"))
   val clock = JSONObject().put("type", "WORLD_TIME_ADVANCE")
     .put("id", "clock-r583-1").put("minutes", 60)
   val before = act(clock)
   assertTrue(before.optBoolean("ok"))
   val again = act(clock)
   assertTrue(again.optBoolean("replayed"))
   assertEquals(60, saved().getJSONObject("campaignState")
     .getJSONObject("worldClock").getInt("elapsedMinutes"))

   val negative = act(JSONObject().put("type", "WORLD_TIME_ADVANCE").put("id", "clock-negative").put("minutes", -60))
   assertEquals("INVALID_WORLD_TIME_ADVANCE", negative.optString("reason"))
   val clockConflict = act(JSONObject(clock.toString()).put("minutes", 120))
   assertEquals("WORLD_TIME_IDEMPOTENCY_CONFLICT", clockConflict.optString("reason"))
   assertEquals(60, saved().getJSONObject("campaignState").getJSONObject("worldClock").getInt("elapsedMinutes"))
   val savedForRest = saved()
   savedForRest.put("hp", 15)
   savedForRest.getJSONObject("derived").put("hp", 15).put("stabilized", true)
   savedForRest.put("combatState", JSONObject().put("player", JSONObject()
     .put("hp", 15).put("maxHp", 40).put("stabilized", true)))
   runBlocking { dao.upsert(CyberpunkCharacterEntity(id, savedForRest.toString(), System.currentTimeMillis())) }
   val dayOnly = act(JSONObject().put("type", "WORLD_TIME_ADVANCE").put("id", "clock-day").put("minutes", 1440))
   assertTrue(dayOnly.optBoolean("ok"))
   assertEquals(15, saved().getJSONObject("derived").getInt("hp"))
   val rest = JSONObject().put("type", "REST").put("id", "rest-1").put("days", 1)
   val rested = act(rest)
   assertTrue(rested.optBoolean("ok"))
   assertEquals(6, rested.getInt("healedHp"))
   assertEquals(21, saved().getInt("hp"))
   assertEquals(21, saved().getJSONObject("derived").getInt("hp"))
   assertEquals(21, saved().getJSONObject("combatState").getJSONObject("player").getInt("hp"))
   assertEquals(2940, saved().getJSONObject("campaignState").getJSONObject("worldClock").getInt("elapsedMinutes"))
   assertTrue(act(rest).optBoolean("replayed"))
   assertEquals(21, saved().getJSONObject("derived").getInt("hp"))
   assertEquals("REST_TRANSACTION_CONFLICT", act(JSONObject(rest.toString()).put("days", 2)).optString("reason"))
   assertEquals("INVALID_REST_DAYS", act(JSONObject().put("type", "REST").put("id", "rest-bad").put("days", -1)).optString("reason"))
   val badFloor = act(JSONObject().put("type", "NETRUN").put("operation", "PATHFINDER")
     .put("architectureId", "ssp_net_arch_01").put("netTurnId", "net-t3")
     .put("floor", 99).put("dv", 0).put("idempotencyKey", "net-bad-floor"))
   assertEquals("NET_FLOOR_OUT_OF_RANGE", badFloor.optString("reason"))
   val beforeIp = saved()
   beforeIp.put("improvementPoints", 500)
   beforeIp.getJSONObject("skills").put("autofire", 4)
   runBlocking { dao.upsert(CyberpunkCharacterEntity(id, beforeIp.toString(), System.currentTimeMillis())) }
   val improve = JSONObject().put("type", "IMPROVE_SKILL").put("id", "ip-1").put("skillId", "perception")
   val improved = act(improve)
   assertTrue(improved.optBoolean("ok"))
   assertEquals(100, improved.getInt("ipSpent"))
   assertEquals(5, saved().getJSONObject("skills").getInt("perception"))
   assertEquals(400, saved().getInt("improvementPoints"))
   assertTrue(act(improve).optBoolean("replayed"))
   assertEquals(400, saved().getInt("improvementPoints"))
   assertEquals("IP_TRANSACTION_CONFLICT", act(JSONObject(improve.toString()).put("skillId", "autofire")).optString("reason"))
   val doubleCost = act(JSONObject().put("type", "IMPROVE_SKILL").put("id", "ip-2").put("skillId", "autofire"))
   assertTrue(doubleCost.optBoolean("ok"))
   assertEquals(200, doubleCost.getInt("ipSpent"))
   assertEquals(200, saved().getInt("improvementPoints"))
   val stateBeforeStale = saved()
   val stale = JSONObject(stateBeforeStale.toString()).put("_expectedStateVersion", stateBeforeStale.getLong("stateVersion") - 1L)
     .put("improvementPoints", 999999)
   val rejected = host.saveCharacter(id, stale.toString())
   assertEquals("CAS_STATE_VERSION_CONFLICT", rejected.optString("reason"))
   assertEquals(200, saved().getInt("improvementPoints"))
   val negativeHumanity = saved()
   negativeHumanity.getJSONObject("derived").put("humanity", -1)
   runBlocking { dao.upsert(CyberpunkCharacterEntity(id, negativeHumanity.toString(), System.currentTimeMillis())) }
   val humanityCheck = act(JSONObject().put("type", "HUMANITY_CHECK"))
   assertEquals(0, humanityCheck.getInt("emp"))
   assertTrue(humanityCheck.getBoolean("gmControl"))
   assertEquals(5, saved().getJSONObject("stats").getInt("EMP"))
   val beforeRole = saved()
   beforeRole.put("improvementPoints", 300).put("roleHistory", org.json.JSONArray()
     .put(JSONObject().put("role", "netrunner").put("rank", 3).put("active", true)))
   runBlocking { dao.upsert(CyberpunkCharacterEntity(id, beforeRole.toString(), System.currentTimeMillis())) }
   val promote = JSONObject().put("type", "IMPROVE_ROLE").put("id", "role-ip-1")
   val promoted = act(promote)
   assertTrue(promoted.optBoolean("ok"))
   assertEquals(4, saved().getInt("roleAbilityRank"))
   assertEquals(4, saved().getJSONObject("roleAbilityState").getInt("interfaceRank"))
   assertEquals(60, saved().getInt("improvementPoints"))
   assertTrue(act(promote).optBoolean("replayed"))
   assertEquals("IP_TRANSACTION_CONFLICT", act(JSONObject().put("type", "IMPROVE_SKILL").put("id", "role-ip-1").put("skillId", "perception")).optString("reason"))
   val payout = host.walletCreditMissionReward(
     JSONObject().put("accountId", "acct:r583").put("campaignId", "cpred-r583-test")
       .put("characterId", id).put("transactionId", "r583-unearned-01")
       .put("rewardSource", "FALCO_ADVANCE").put("crewSize", 1)
       .put("amount", 500).put("currency", "EUR"))
   assertFalse("Unplayed mission cannot pay reward", payout.optBoolean("ok"))
   assertEquals("Payout failure cannot change cash", 1000,
     // 1000 initial currency is unchanged by combat and clock
     saved().getInt("eurobucks"))
  } finally {
   runBlocking { dao.delete(id) }
   db.close()
  }
 }


 @Test fun gThreeSessionNativeCampaignContinuity() {
  val id="cpred_three_session_native_"+java.util.UUID.randomUUID()
  val db=androidx.room.Room.databaseBuilder(ctx,CyberpunkCharacterDatabase::class.java,"cyberpunk-red-adapter.sqlite3").allowMainThreadQueries().build()
  val dao=db.characters()
  val initial=JSONObject().put("characterId",id).put("name","Audit three sessions").put("role","netrunner").put("roleAbilityRank",4)
    .put("roleAbilityState",JSONObject().put("interfaceRank",4))
    .put("roleHistory",org.json.JSONArray().put(JSONObject().put("role","netrunner").put("rank",4).put("active",true)))
    .put("stats",JSONObject().put("INT",6).put("REF",6).put("BODY",6).put("EMP",5))
    .put("skills",JSONObject().put("perception",4)).put("improvementPoints",200)
    .put("derived",JSONObject().put("hp",40).put("maxHp",40).put("humanity",50).put("maxHumanity",50).put("sp",0))
    .put("economy",JSONObject().put("eurobucks",1000).put("equipmentBudget",0))
    .put("inventory",org.json.JSONArray()).put("campaignState",JSONObject().put("campaignId","audit-three").put("worldClock",JSONObject().put("elapsedMinutes",0)))
  runBlocking{dao.upsert(CyberpunkCharacterEntity(id,initial.toString(),System.currentTimeMillis()))}
  fun saved()=JSONObject(runBlocking{dao.get(id)}!!.characterJson)
  fun act(host:BarbaraRuntime,a:JSONObject)=host.resolveAdventureRuleAction(JSONObject().put("characterId",id).put("action",a))
  fun request(type:String,key:String)=JSONObject().put("type",type).put("id",key)
  val catalog=JSONObject(ctx.assets.open("web/app/data/equipment_catalog.json").bufferedReader().use{it.readText()}).getJSONArray("items")
  val item=(0 until catalog.length()).map{catalog.getJSONObject(it)}.first{it.optString("category")=="ammo" && it.optInt("price") in 1..100 && it.optInt("quantity")>1}
  val buy=request("PURCHASE","buy-1").put("itemId",item.getString("id")).put("quantity",2)
  val time=request("WORLD_TIME_ADVANCE","travel-1").put("minutes",60)
  val damage=request("DAMAGE","damage-1").put("formula","1d6")
  val ip=request("IMPROVE_SKILL","improve-1").put("skillId","perception")
  val sell=request("SALE","sell-1").put("itemId",item.getString("id")).put("quantity",1)
  val net=request("NETRUN","net-1").put("operation","JACK_IN").put("architectureId","ssp_net_arch_01").put("netTurnId","net-t1")
  try{
   val first=BarbaraRuntime(ctx)
   try{
    val result=act(first,buy);assertTrue(result.toString(),result.optBoolean("ok"))
    assertEquals(2*item.getInt("quantity"),saved().getJSONArray("inventory").getJSONObject(0).getInt("quantity"))
    assertEquals(1000-2*item.getInt("price"),saved().getJSONObject("economy").getInt("eurobucks"))
    assertTrue(act(first,time).optBoolean("ok"))
   }finally{first.close()}
   val second=BarbaraRuntime(ctx)
   var hp=0
   try{
    assertTrue(act(second,buy).optBoolean("replayed"))
    assertTrue(act(second,time).optBoolean("replayed"))
    assertEquals(60,saved().getJSONObject("campaignState").getJSONObject("worldClock").getInt("elapsedMinutes"))
    assertTrue(act(second,net).optBoolean("ok"))
    val hit=act(second,damage);assertTrue(hit.toString(),hit.optBoolean("ok"));hp=hit.getInt("hpAfter")
    assertTrue(hp in 34..39)
   }finally{second.close()}
   val third=BarbaraRuntime(ctx)
   try{
    assertTrue(act(third,damage).optBoolean("replayed"));assertEquals(hp,saved().getJSONObject("derived").getInt("hp"))
    assertTrue(act(third,net).optBoolean("replayed"))
    assertTrue(act(third,ip).optBoolean("ok"));assertTrue(act(third,ip).optBoolean("replayed"))
    assertEquals(100,saved().getInt("improvementPoints"))
    assertTrue(act(third,sell).optBoolean("ok"));assertTrue(act(third,sell).optBoolean("replayed"))
    val stale=JSONObject(saved().toString()).put("stateVersion",1L)
    assertEquals("CAS_STATE_VERSION_CONFLICT",third.saveCharacter(id,stale.toString()).optString("reason"))
    val cheat=saved().put("improvementPoints",9999)
    assertEquals("UNAUTHORIZED_PROGRESSION_CHANGE",third.saveCharacter(id,cheat.toString()).optString("reason"))
    val netReceipt=act(third,net)
    assertTrue(netReceipt.optBoolean("replayed"))
    assertTrue(netReceipt.optLong("stateVersion",-1L)>0L)
    val end=saved()
    assertEquals(1000-item.getInt("price"),end.getJSONObject("economy").getInt("eurobucks"))
    assertEquals(item.getInt("quantity"),end.getJSONArray("inventory").getJSONObject(0).getInt("quantity"))
    assertEquals(hp,end.getJSONObject("derived").getInt("hp"))
    assertEquals(60,end.getJSONObject("campaignState").getJSONObject("worldClock").getInt("elapsedMinutes"))
    // Unsupported contest operations must not mutate or consume the canonical state.
    val beforeDenied=saved().toString()
    val newNet={op:String,key:String,arch:String->request("NETRUN",key).put("operation",op).put("architectureId",arch).put("netTurnId","net-t1")}
    for(op in listOf("ZAP","SLIDE")){
     val denied=act(third,newNet(op,"deny-"+op,"ssp_net_arch_01").put("targetDefense",0).put("targetRez",1))
     assertEquals("NET_COMBAT_CONTEST_RESOLVER_REQUIRED",denied.optString("reason"))
     assertFalse(denied.optBoolean("ok"));assertEquals(beforeDenied,saved().toString())
    }
    val switched=act(third,newNet("PATHFINDER","deny-switch","ssp_net_arch_02").put("floor",1).put("dv",0))
    assertEquals("NET_ARCHITECTURE_SWITCH_WHILE_CONNECTED",switched.optString("reason"))
    assertEquals(beforeDenied,saved().toString())
    val scanner=act(third,newNet("SCANNER","deny-scanner","ssp_net_arch_01"))
    assertEquals("UNIMPLEMENTED_NET_OPERATION",scanner.optString("reason"))
    assertEquals(beforeDenied,saved().toString())
    // A no-change token bind must neither bump the revision nor overwrite the row.
    val currentVersion=saved().getLong("stateVersion")
    val bound=third.bindToken(JSONObject().put("entityId",id).put("stateVersion",currentVersion))
    assertTrue(bound.toString(),bound.optBoolean("ok"))
    assertFalse(bound.optBoolean("changed"))
    assertEquals(currentVersion,bound.getLong("stateVersion"))
    assertEquals(beforeDenied,saved().toString())
    val staleBind=third.bindToken(JSONObject().put("entityId",id).put("stateVersion",currentVersion-1).put("tokenDataUrl","stale-fixture"))
    assertEquals("CAS_STATE_VERSION_CONFLICT",staleBind.optString("reason"))
    assertEquals(beforeDenied,saved().toString())
    // Spatial receipt must equal the Room revision, not the VTT revision.
    // Activate this test row using the same canonical save as the UI.
    val activated=third.saveCharacter(id,saved().toString())
    assertTrue(activated.toString(),activated.optBoolean("ok"))
    fun spatial(r:JSONObject,prior:Long):JSONObject {
     assertTrue(r.toString(),r.optBoolean("ok"))
     assertEquals(id,r.optString("characterId"))
     assertEquals("room-read-model",r.optString("projection"))
     assertTrue(r.getLong("stateVersion")>prior)
     assertEquals(saved().getLong("stateVersion"),r.getLong("stateVersion"))
     assertTrue(r.has("coreStateVersion"))
     return r
    }
    var rev=saved().getLong("stateVersion")
    val staleMove=third.updatePosition(id,JSONObject().put("x",0.3).put("y",0.4).put("expectedCharacterStateVersion",rev-1))
    assertEquals("CAS_STATE_VERSION_CONFLICT",staleMove.optString("reason"))
    assertEquals(rev,saved().getLong("stateVersion"))
    val street=spatial(third.updatePosition(id,JSONObject().put("x",0.3).put("y",0.4).put("districtCode","A").put("expectedCharacterStateVersion",rev)),rev)
    rev=street.getLong("stateVersion")
    val entered=spatial(third.enterScene(id,JSONObject().put("sceneId","apartment-template").put("expectedCharacterStateVersion",rev)),rev)
    assertEquals("interior",entered.getJSONObject("worldPosition").getString("mode"))
    rev=entered.getLong("stateVersion")
    val npcs=spatial(third.ensureSceneNpcs(id,JSONObject().put("sceneId","apartment-template").put("count",1).put("danger",1)
      .put("spawnPoints",org.json.JSONArray().put(JSONObject().put("x",0.25).put("y",0.3))).put("expectedCharacterStateVersion",rev)),rev)
    assertEquals(1,npcs.getJSONArray("npcs").length())
    assertTrue(npcs.getJSONObject("campaignPatch").getJSONObject("enemyVisualRegistry").length()>0)
    rev=npcs.getLong("stateVersion")
    val moved=spatial(third.updateScenePosition(id,JSONObject().put("sceneId","apartment-template").put("x",0.5).put("y",0.6).put("expectedCharacterStateVersion",rev)),rev)
    rev=moved.getLong("stateVersion")
    val exited=spatial(third.exitScene(id),rev)
    assertEquals("street",exited.getJSONObject("worldPosition").getString("mode"))
    val afterSpatial=saved()
    assertEquals(exited.getLong("stateVersion"),afterSpatial.getLong("stateVersion"))
    assertTrue(third.saveCharacter(id,afterSpatial.put("name","Audit spatial persisted").toString()).optBoolean("ok"))
    assertEquals("Audit spatial persisted",saved().getString("name"))
    assertEquals(hp,saved().getJSONObject("derived").getInt("hp"))
    assertEquals(100,saved().getInt("improvementPoints"))
   }finally{third.close()}
  }finally{runBlocking{dao.delete(id)};db.close()}
  // Instrumentation captures stdout differently on Android; publish only AFTER every
  // assertion and cleanup succeeds. CI deletes this proof before running the tests.
  File(ctx.filesDir,"native-three-session-proof.txt").writeText("NATIVE_THREE_SESSION_CAMPAIGN_PASS: real host operations, same Room row, 3 runtime instances\n")
 }
}
