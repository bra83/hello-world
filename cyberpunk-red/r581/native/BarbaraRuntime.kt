package com.braseiro.cyberpunkred

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.Room
import barbara.integration.*
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile

/**
 * Host Android do Cyberpunk RED V4.0.0 sobre o pacote de regras estável 3.3.3.
 *
 * A posição do mapa NÃO é verdade paralela da UI: o token "player" é persistido pelo
 * VttAuthority do Motor Bárbara (DurableStateStore/CAS). A ficha recebe apenas uma projeção
 * normalizada desse estado para exportação e restauração visual.
 */
class BarbaraRuntime(private val context: Context) {
    companion object {
        const val WORLD_ID = "cpred-main-v4"
        const val CAMPAIGN_ID = "cpred-main-campaign-v4"
        const val LEGACY_WORLD_ID = "cpred-main"
        const val SYSTEM_ID = "cyberpunk-red"
        const val SYSTEM_VERSION = "4.0.0"
        const val PLAYER_TOKEN_ID = "player"
        const val PLAYER_ACTOR_ID = "player"
        const val MAP_WIDTH = 6600.0
        const val MAP_HEIGHT = 10200.0
        const val PACKAGE_ASSET = "barbara/cyberpunk-red-4.0.0.zip"
        const val PACKAGE_SHA256 = "4ee372ef851b1ba78d79bdded343138704c8e12465e9143bc63657aba357f6b8"
        const val LEGACY_PACKAGE_ASSET = "barbara/cyberpunk-red-3.3.3.zip"
        const val LEGACY_PACKAGE_SHA256 = "b9411d8c9b25d873796adc80b2618b22873a8b508811d7591e4ce43bc7d89594"
        const val UPDATER_PUBLIC_KEY_B64 = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAxexhp8D20peB/tvefF+G2gg2Y2WYsbn1Ef9uLa87vAnZwk/tPEDrNDSksXq5QcKp7pCnL/lgtapidSnZE7mryFX7o5d2XSN1xdMkRjcJJt1h/ZLqIZxz8n+gGqhpa3z/COJWisgBQIXRvH3cHOUp8VNMsMd35vvl11WnGcp/5lhcXXJUCZbv7x53jwZlLPHTTZ9Fr+32IAB8vtpvct9j+Pvp23stlB/61o+5ZcKLH61zsaTdMvdYVhmbhGQ1jIgJ5odDlzwZIw96qjFhoWdZ30pO+9Z4Fri6e3mbKSgtHrZtcrHq9vv7oOT2wFrpNuvtmSKAtU/OxWe+yxJQH73b5QIDAQAB"
        const val DEFAULT_GITHUB_UPDATE_MANIFEST_URL = "https://github.com/bra83/hello-world/releases/download/cyberpunk-red-r572-ota-feed/cpred-r572-ota-manifest.json"
        private val canonicalTurnLock = Any()
    }

    val gateway: BarbaraGateway
    val characters: CyberpunkCharacterDao
    private val prefs = context.getSharedPreferences("cpred-barbara", Context.MODE_PRIVATE)
    private val secretStore = SecureSecretStore(context)
    private val ttsService = GeminiTtsService(context, secretStore)
    private val androidTtsService = AndroidTtsService(context)
    private var coreStatus: JSONObject = JSONObject().put("ok", false).put("state", "not_started")

    /**
     * Banco visual local de NPCs. O catálogo é asset-only e não é autoridade de
     * identidade: o vínculo definitivo fica no campaignState do personagem/save.
     */
    private val enemyTokenCatalog: JSONArray by lazy {
        val raw = context.assets.open("web/app/assets/tokens/enemies/catalog.json")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        JSONObject(raw).getJSONArray("items")
    }

    private val equipmentCatalog: JSONArray by lazy {
        val raw = context.assets.open("web/app/data/equipment_catalog.json")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        JSONObject(raw).getJSONArray("items")
    }

    private fun loadEquipmentArray(path: String, key: String = "items"): JSONArray {
        val raw = context.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
        return JSONObject(raw).optJSONArray(key) ?: JSONArray()
    }

    private val supplementalEquipmentCatalog: JSONArray by lazy {
        val out = JSONArray()
        val sources = listOf(
            "web/app/data/black_chrome_catalog.json" to "items",
            "web/app/data/interface_red_catalog.json" to "items",
            "web/app/data/going_quiet_catalog.json" to "items",
            "web/app/data/cyberchair_catalog.json" to "items",
            "web/app/data/hope_reborn_equipment.json" to "items",
            "web/app/data/cemk_cyberware_catalog.json" to "items",
            "web/app/data/interface_red_vol2_mechanics.json" to "gunmasWeapons",
        )
        for ((path, key) in sources) {
            val rows = loadEquipmentArray(path, key)
            for (i in 0 until rows.length()) out.put(JSONObject(rows.getJSONObject(i).toString()))
        }
        out
    }

    private fun dynamicOldGunItem(character: JSONObject?, itemId: String): JSONObject? {
        val conversions = character?.optJSONObject("campaignState")
            ?.optJSONObject("worldSystems")?.optJSONObject("oldGuns")?.optJSONArray("conversions") ?: return null
        for (i in 0 until conversions.length()) {
            val item = conversions.optJSONObject(i)?.optJSONObject("item") ?: continue
            if (item.optString("id") == itemId) return item
        }
        return null
    }

    private fun equipmentItem(itemId: String, character: JSONObject? = null): JSONObject? {
        for (catalog in listOf(equipmentCatalog, supplementalEquipmentCatalog)) {
            for (i in 0 until catalog.length()) {
                val item = catalog.optJSONObject(i) ?: continue
                if (item.optString("id") == itemId) return item
            }
        }
        return dynamicOldGunItem(character, itemId)
    }


    private fun campaignStateOf(character: JSONObject): JSONObject =
        character.optJSONObject("campaignState") ?: JSONObject().also { character.put("campaignState", it) }

    private fun enemyVisualRegistry(campaign: JSONObject): JSONObject =
        campaign.optJSONObject("enemyVisualRegistry") ?: JSONObject().also { campaign.put("enemyVisualRegistry", it) }

    private fun consumedEnemyVisualIds(campaign: JSONObject): Pair<JSONArray, MutableSet<String>> {
        val arr = campaign.optJSONArray("consumedEnemyVisualIds") ?: JSONArray().also { campaign.put("consumedEnemyVisualIds", it) }
        val set = mutableSetOf<String>()
        for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(set::add)
        return arr to set
    }

    private fun normalizeSex(value: String?): String? = when (value?.lowercase()) {
        "male", "masculino", "m" -> "male"
        "female", "feminino", "f" -> "female"
        else -> null
    }

    private fun normalizeAgeGroup(value: String?): String? {
        val raw = value?.trim()?.lowercase()?.replace('_','-') ?: return null
        raw.toIntOrNull()?.let { age ->
            return when {
                age < 25 -> "young"
                age < 40 -> "adult"
                age < 60 -> "middle"
                else -> "senior"
            }
        }
        return when (raw) {
            "young", "jovem", "18-24" -> "young"
            "adult", "adulta", "adulto", "25-39" -> "adult"
            "middle", "middle-age", "middle-aged", "meia-idade", "40-59" -> "middle"
            "senior", "elder", "elderly", "idosa", "idoso", "60+" -> "senior"
            else -> null
        }
    }

    private fun normalizeAppearanceGroup(value: String?): String? {
        val v = value?.lowercase()?.trim()?.replace(' ', '_') ?: return null
        return when (v) {
            "black", "negra", "negro", "african", "africana", "africano", "afro", "afrodescendente", "afro-descendente" -> "black"
            "white", "branca", "branco", "caucasian", "caucasiana", "caucasiano" -> "white"
            "east_asian", "leste-asiatica", "leste-asiático", "leste-asiática", "asian", "asiatica", "asiático", "asiática" -> "east_asian"
            "southeast_asian", "sudeste-asiatica", "sudeste-asiático", "sudeste-asiática" -> "southeast_asian"
            "south_asian", "sul-asiatica", "sul-asiático", "sul-asiática", "indian", "indiana", "indiano" -> "south_asian"
            "latino", "latina", "latino-americana", "latino-americano", "hispanic", "hispanica", "hispânico", "hispânica" -> "latino"
            "middle_eastern", "oriente_medio", "oriente-medio", "oriente_médio", "arab", "arabe", "árabe" -> "middle_eastern"
            "indigenous", "indigena", "indígena", "native", "native_american" -> "indigenous"
            else -> null
        }
    }

    private fun demographicProfile(seed: Int, requested: JSONObject?): JSONObject {
        val sexes = listOf("female", "male")
        val ages = listOf("young", "adult", "middle", "senior")
        val appearances = listOf("black", "white", "east_asian", "southeast_asian", "south_asian", "latino", "middle_eastern", "indigenous")
        val sex = normalizeSex(requested?.optString("sex")) ?: sexes[seed % sexes.size]
        val age = normalizeAgeGroup(requested?.let { it.optString("ageGroup", it.optString("age")) }) ?: ages[(seed / 5) % ages.size]
        val appearance = normalizeAppearanceGroup(requested?.let { it.optString("appearanceGroup", it.optString("race")) }) ?: appearances[(seed / 11) % appearances.size]
        return JSONObject().put("sex", sex).put("ageGroup", age).put("appearanceGroup", appearance).put("race", appearance)
    }

    private fun allocateEnemyVisual(
        enemyId: String,
        profile: JSONObject,
        registry: JSONObject,
        consumedArray: JSONArray,
        consumed: MutableSet<String>,
    ): JSONObject {
        registry.optJSONObject(enemyId)?.let { return it }
        val sex = profile.getString("sex")
        val age = profile.getString("ageGroup")
        val appearance = profile.getString("appearanceGroup")
        val candidates = mutableListOf<JSONObject>()
        for (i in 0 until enemyTokenCatalog.length()) {
            val item = enemyTokenCatalog.getJSONObject(i)
            if (item.optString("sex") == sex && item.optString("ageGroup") == age &&
                item.optString("appearanceGroup") == appearance && !consumed.contains(item.optString("id"))) {
                candidates += item
            }
        }
        require(candidates.isNotEmpty()) {
            "Banco visual esgotado para sex=$sex age=$age appearance=$appearance; não é permitido reciclar token."
        }
        val chosen = candidates[((enemyId.hashCode() and Int.MAX_VALUE) % candidates.size)]
        val visual = JSONObject()
            .put("enemyId", enemyId)
            .put("visualId", chosen.getString("id"))
            .put("tokenSrc", chosen.getString("src"))
            .put("sex", sex)
            .put("sexLabel", chosen.optString("sexLabel"))
            .put("ageGroup", age)
            .put("ageLabel", chosen.optString("ageLabel"))
            .put("ageRange", chosen.optString("ageRange"))
            .put("appearanceGroup", appearance)
            .put("race", appearance)
            .put("appearanceLabel", chosen.optString("appearanceLabel"))
            .put("status", "alive")
            .put("firstSeenAt", System.currentTimeMillis())
            .put("lastSeenAt", System.currentTimeMillis())
        registry.put(enemyId, visual)
        val id = chosen.getString("id")
        if (consumed.add(id)) consumedArray.put(id)
        return visual
    }

    init {
        if (!Python.isStarted()) Python.start(AndroidPlatform(context))
        gateway = BarbaraGateway()
        val db = Room.databaseBuilder(
            context,
            CyberpunkCharacterDatabase::class.java,
            "cyberpunk-red-adapter.sqlite3",
        ).build()
        characters = db.characters()
        configureCoreAndWorld()
    }

    private fun configureCoreAndWorld() {
        coreStatus = try {
            val apiKey = secretStore.apiKey()
            val ragPath = File(context.filesDir, "barbara-rag.sqlite3").absolutePath
            val configured = gateway.configure(
                apiKey = apiKey,
                model = secretStore.textModel(),
                ragDbPath = ragPath,
                useGemini = apiKey != null,
            )
            val supervisor = gateway.configureExternalSupervisor(
                systemId = SYSTEM_ID,
                systemVersion = SYSTEM_VERSION,
                capabilities = JSONArray(
                    listOf(
                        "character_creation", "living_world", "persistent_npcs",
                        "atlas.navigation", "atlas.street_routing", "dynamic_pois",
                        "vtt.tokens", "vtt.scene_collision", "vtt.fog", "vtt.npcs", "vtt.authoritative_geometry_gate", "vtt.persistent_enemy_visuals",
                        "npc.visual_identity_registry", "npc.demographic_token_match", "npc.dead_token_reservation",
                        "vehicles.basic", "vehicles.land_control", "vehicles.maneuvers", "vehicles.ramming",
                        "combat.spatial", "combat.dedicated_vtt", "combat.turn_manager", "combat.targeting_ui", "combat.cover_ui",
                        "combat.melee", "combat.critical_injuries", "combat.death_save", "combat.suppressive_fire", "combat.binary_destructible_cover",
                        "medical.stabilization", "medical.speedheal", "netrunning.interface_actions", "netrunning.scanner", "netrunning.slide", "netrunning.virus",
                        "audio.procedural_offline", "rag.user_corpus_import", "dice3d.physical_top_face_verified",
                    )
                ),
                datasets = JSONObject()
                    .put("locale", "pt-BR")
                    .put("atlasNamespace", "cyberpunk-red/night-city-2045")
                    .put("atlasDimensions", JSONObject().put("width", MAP_WIDTH).put("height", MAP_HEIGHT))
                    .put("rulesAuthority", "adapter")
                    .put("worldAuthority", "barbara-core"),
                metadata = JSONObject()
                    .put("appId", "com.braseiro.cyberpunkred")
                    .put("adapterVersion", SYSTEM_VERSION)
                    .put("minimumBarbaraCoreVersion", "1.1.2")
                    .put("maximumTestedBarbaraCoreVersion", "1.1.2"),
            )

            val platformRoot = File(context.filesDir, "barbara-platform").apply { mkdirs() }
            val platform = gateway.configurePlatform(platformRoot.absolutePath)
            val legacyPackage = copyAssetIfNeeded(LEGACY_PACKAGE_ASSET, File(context.filesDir, "packages/cyberpunk-red-3.3.3.zip"))
            ensureSystemPackage(legacyPackage, "3.3.3", LEGACY_PACKAGE_SHA256)
            val packageFile = copyAssetIfNeeded(PACKAGE_ASSET, File(context.filesDir, "packages/cyberpunk-red-4.0.0.zip"))
            ensureSystemPackage(packageFile, SYSTEM_VERSION, PACKAGE_SHA256)
            ensureWorld()
            ensureActiveWorldSelection()
            val vtt = ensureAtlasVtt()
            migrateLegacyProjectionIfNeeded()

            JSONObject()
                .put("ok", true)
                .put("coreVersion", "1.1.2")
                .put("adapterVersion", SYSTEM_VERSION)
                .put("configured", configured)
                .put("supervisor", supervisor)
                .put("platform", platform)
                .put("worldId", activeWorldId())
                .put("campaignId", CAMPAIGN_ID)
                .put("sourceOfTruth", JSONObject()
                    .put("campaign", "barbara-platform-durable-state-store")
                    .put("spatial", "barbara-vtt-authority")
                    .put("characterRoom", "read-only-projection-after-core-commit")
                    .put("narrative", "barbara-supervised-presentation"))
                .put("atlas", JSONObject().put("id", "night-city-2045").put("width", MAP_WIDTH).put("height", MAP_HEIGHT))
                .put("vttStateVersion", vtt.optInt("state_version", -1))
                .put("geminiConfigured", apiKey != null)
        } catch (t: Throwable) {
            JSONObject()
                .put("ok", false)
                .put("coreVersion", "1.1.2")
                .put("adapterVersion", SYSTEM_VERSION)
                .put("error", t.message ?: t.javaClass.simpleName)
        }
    }

    private fun copyAssetIfNeeded(assetPath: String, target: File): File {
        target.parentFile?.mkdirs()
        if (!target.exists() || target.length() == 0L) {
            context.assets.open(assetPath).use { input -> target.outputStream().use(input::copyTo) }
        }
        return target
    }

    private fun ensureSystemPackage(packageFile: File, version: String, sha256: String) {
        val installed = gateway.platformPackages()
        val found = (0 until installed.length()).any { i ->
            val manifest = installed.optJSONObject(i)?.optJSONObject("manifest")
            manifest?.optString("type") == "system" &&
                manifest.optString("id") == SYSTEM_ID &&
                manifest.optString("version") == version
        }
        if (!found) gateway.platformInstallPackage(packageFile.absolutePath, sha256)
    }

    /**
     * R5.45 self-healing platform bootstrap.
     *
     * The Gemini key/model can be changed after a partial startup. Previously that only
     * reconfigured the LLM and left BarbaraPlatform null, so the first player action failed
     * with `barbara_platform_not_configured`. Any canonical turn now re-establishes the
     * durable platform/world/VTT before mutation. This intentionally does not run the legacy
     * projection migration (which can itself commit a canonical turn).
     */
    private fun ensurePlatformReadyForTurn(): JSONObject {
        val platformRoot = File(context.filesDir, "barbara-platform").apply { mkdirs() }
        val platform = gateway.configurePlatform(platformRoot.absolutePath)
        val legacyPackage = copyAssetIfNeeded(LEGACY_PACKAGE_ASSET, File(context.filesDir, "packages/cyberpunk-red-3.3.3.zip"))
        ensureSystemPackage(legacyPackage, "3.3.3", LEGACY_PACKAGE_SHA256)
        val packageFile = copyAssetIfNeeded(PACKAGE_ASSET, File(context.filesDir, "packages/cyberpunk-red-4.0.0.zip"))
        ensureSystemPackage(packageFile, SYSTEM_VERSION, PACKAGE_SHA256)
        ensureWorld()
        ensureActiveWorldSelection()
        val vtt = ensureAtlasVtt()
        coreStatus
            .put("platformRecovered", true)
            .put("platform", platform)
            .put("worldId", activeWorldId())
            .put("vttStateVersion", vtt.optInt("state_version", -1))
        return platform
    }

    private fun ensureWorld() {
        val worlds = gateway.platformWorlds()
        val found = (0 until worlds.length()).any { i -> worlds.optJSONObject(i)?.optString("world_id") == WORLD_ID }
        if (!found) {
            val legacyFound = (0 until worlds.length()).any { i -> worlds.optJSONObject(i)?.optString("world_id") == LEGACY_WORLD_ID }
            if (legacyFound && !prefs.getBoolean("v4LegacyBackupCreated", false)) {
                val target = File(backupDirectory(), "${System.currentTimeMillis()}_migration-v3-to-v4.barbara-world.zip")
                gateway.platformBackupWorld(LEGACY_WORLD_ID, target.absolutePath)
                prefs.edit().putBoolean("v4LegacyBackupCreated", true).putBoolean("v4ProjectionMigrationPending", true).apply()
            }
            gateway.platformCreateWorld(
                worldId = WORLD_ID,
                title = "Cyberpunk RED — Night City 2045",
                systemId = SYSTEM_ID,
                systemVersion = SYSTEM_VERSION,
                campaignId = CAMPAIGN_ID,
            )
        }
    }

    /**
     * V3 Worlds remain recoverable as a native backup. The Room record is only the
     * last committed projection, but it is sufficient to seed the V4 World without
     * silently mutating or deleting the original campaign.
     */
    private fun migrateLegacyProjectionIfNeeded() {
        if (!prefs.getBoolean("v4ProjectionMigrationPending", false)) return
        val id = activeCharacterId()
        val raw = id?.let(::storedCharacter)
        if (id != null && raw != null) {
            val character = JSONObject(raw)
            val position = character.optJSONObject("worldPosition") ?: JSONObject()
            val street = if (position.optString("mode") == "interior")
                position.optJSONObject("returnStreet") ?: position
            else position
            character.put("worldPosition", JSONObject(street.toString()).put("mode", "street").put("atlasId", "night-city-2045"))
            val campaign = character.optJSONObject("campaignState") ?: JSONObject().also { character.put("campaignState", it) }
            campaign.put("v4Migration", JSONObject()
                .put("sourceWorldId", LEGACY_WORLD_ID)
                .put("backupCreated", true)
                .put("migratedAtEpochMs", System.currentTimeMillis()))
            saveCharacter(id, character.toString())
            if (street.has("x") && street.has("y")) updatePosition(id, JSONObject()
                .put("x", street.optDouble("x", 0.5))
                .put("y", street.optDouble("y", 0.5))
                .put("travelMode", street.optString("travelMode", "walk")))
        }
        prefs.edit().putBoolean("v4ProjectionMigrationPending", false).apply()
    }

    /** Seed the canonical atlas unless a persisted tactical scene is already active. */
    private fun ensureAtlasVtt(): JSONObject {
        var snap = gateway.platformVttSnapshot(activeWorldId(), PLAYER_ACTOR_ID, "gm")
        var version = snap.getInt("state_version")
        var state = snap.getJSONObject("state")
        val existingMap = state.optJSONObject("map") ?: JSONObject()
        val sceneActive = sceneIdFromMap(existingMap) != null

        if (!sceneActive) {
            val grid = state.optJSONObject("grid") ?: JSONObject()
            if (grid.optInt("size") != 30 || grid.optString("unit") != "atlas-cell") {
                val out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "gm", JSONObject()
                    .put("command_id", "atlas-grid-${UUID.randomUUID()}")
                    .put("base_version", version)
                    .put("command", "set_grid")
                    .put("grid", JSONObject()
                        .put("type", "square").put("size", 30).put("scale", 1.0).put("unit", "atlas-cell")
                        .put("originX", 0).put("originY", 0).put("orientation", "flat")))
                version = out.getInt("state_version"); state = out.getJSONObject("state")
            }
            val map = state.optJSONObject("map") ?: JSONObject()
            if (map.optDouble("width", -1.0) != MAP_WIDTH || map.optDouble("height", -1.0) != MAP_HEIGHT || map.optString("atlas_namespace") != "cyberpunk-red/night-city-2045") {
                val out = setAtlasMap(version, null)
                version = out.getInt("state_version"); state = out.getJSONObject("state")
            }
        }

        val tokens = state.optJSONObject("tokens") ?: JSONObject()
        if (!tokens.has(PLAYER_TOKEN_ID)) {
            val map = state.optJSONObject("map") ?: JSONObject()
            val w = map.optDouble("width", MAP_WIDTH).takeIf { it > 0 } ?: MAP_WIDTH
            val h = map.optDouble("height", MAP_HEIGHT).takeIf { it > 0 } ?: MAP_HEIGHT
            val out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "gm", JSONObject()
                .put("command_id", "player-${UUID.randomUUID()}")
                .put("base_version", version)
                .put("command", "spawn_token")
                .put("tokenId", PLAYER_TOKEN_ID)
                .put("ownerId", PLAYER_ACTOR_ID)
                .put("entityRef", "player")
                .put("name", "Edgerunner")
                .put("x", w * 0.5)
                .put("y", h * 0.5)
                .put("size", 1.0))
            version = out.getInt("state_version"); state = out.getJSONObject("state")
        }
        return JSONObject().put("state_version", version).put("state", state)
    }

    private fun setAtlasMap(baseVersion: Int, locationId: String?): JSONObject {
        val atlasTile = JSONObject().put("id", "night-city-2045")
            .put("src", "assets/atlas/night_city_2045/atlas-manifest.json")
            .put("x", 0).put("y", 0).put("w", MAP_WIDTH).put("h", MAP_HEIGHT).put("z", 0)
        val map = JSONObject()
            .put("tiles", JSONArray().put(atlasTile))
            .put("width", MAP_WIDTH).put("height", MAP_HEIGHT)
            .put("atlas_namespace", "cyberpunk-red/night-city-2045")
            .put("occluders", JSONArray())
        if (!locationId.isNullOrBlank()) map.put("location_id", locationId)
        return gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "gm", JSONObject()
            .put("command_id", "atlas-map-${UUID.randomUUID()}")
            .put("base_version", baseVersion)
            .put("command", "set_map")
            .put("map", map))
    }

    private fun sceneCatalog(): JSONObject = JSONObject(
        context.assets.open("web/app/assets/scenes/scene_catalog.json").bufferedReader().use { it.readText() }
    )

    /** Scene identity is encoded by the first VTT tile, keeping the Core map schema strict. */
    private fun sceneIdFromMap(map: JSONObject): String? {
        val tiles = map.optJSONArray("tiles") ?: return null
        if (tiles.length() == 0) return null
        val tile = tiles.optJSONObject(0) ?: return null
        val src = tile.optString("src")
        if (!src.startsWith("assets/scenes/")) return null
        return tile.optString("id").takeIf { it.isNotBlank() }
    }

    private fun findScene(sceneId: String): JSONObject {
        val scenes = sceneCatalog().getJSONArray("scenes")
        for (i in 0 until scenes.length()) {
            val scene = scenes.getJSONObject(i)
            if (scene.getString("id") == sceneId) return scene
        }
        error("Cena desconhecida: $sceneId")
    }

    fun status(): JSONObject = JSONObject(coreStatus.toString()).put("worldId", activeWorldId())

    fun geminiSettings(): JSONObject {
        val installed=androidTtsService.installedEngines()
        val found=(0 until installed.length()).map { installed.getJSONObject(it).getString("packageName") }
        val previous=secretStore.androidTtsEnginePackage()
        val migrated=BraseiroAndroidTtsPolicy.migrate(previous,found)
        if (migrated!=previous) secretStore.savePublicSettings(null,null,null,null,androidEnginePackage=migrated,androidVoice="")
        val kokoroPkg = androidTtsService.detectKokoroPackage()
        return JSONObject()
            .put("ok", true)
            .put("configured", secretStore.hasApiKey())
            .put("provider", if (secretStore.hasApiKey()) "gemini" else "local")
            .put("worldId", activeWorldId())
            .put("core", status())
            .put("textModel", secretStore.textModel())
            .put("ttsModel", secretStore.ttsModel())
            .put("voice", secretStore.ttsVoice())
            .put("language", secretStore.ttsLanguage())
            .put("ttsEngine", secretStore.ttsEngine())
            .put("androidVoice", secretStore.androidTtsVoice())
            .put("androidEnginePackage", secretStore.androidTtsEnginePackage())
            .put("voiceProfile", secretStore.voiceProfile())
            .put("voiceStyle", secretStore.voiceStyle())
            .put("ttsSpeed", secretStore.ttsSpeed().toDouble())
            .put("vocalMode", secretStore.vocalMode())
            .put("stripVocalTags", secretStore.stripVocalTags())
            .put("kokoroInstalled", kokoroPkg != null)
            .put("kokoroAvailable", kokoroPkg != null)
            .put("kokoroPackage", kokoroPkg ?: JSONObject.NULL)
            .put("kokoroLabel", if (kokoroPkg != null) "Braseiro Kokoro PT-BR • neural" else JSONObject.NULL)
            .put("installedEngines", androidTtsService.installedEngines())
            .put("installedTtsEngines", androidTtsService.installedEngines())
            .put("androidVoices", androidTtsService.voices())
            .put("geminiVoices", ttsService.availableVoices())
            .put("geminiModels", ttsService.availableModels())
            .put("tts", JSONObject()
                .put("selectedEngine", secretStore.ttsEngine())
                .put("gemini", ttsService.status())
                .put("android", androidTtsService.status()))
    }

    fun saveGeminiSettings(payload: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        val requestedEngine = payload.optString("ttsEngine").takeIf { it.isNotBlank() }
        if (requestedEngine!=null && requestedEngine!=secretStore.ttsEngine()) {
            val local=androidTtsService.status();val remote=ttsService.status()
            check(!local.optBoolean("speaking") && remote.optString("state") !in listOf("queued","generating","playing")) { "Pare a narração antes de trocar o provedor de voz" }
        }
        val kokoroPkg = androidTtsService.detectKokoroPackage()
        val rawPkg = if (payload.has("androidEnginePackage")) payload.optString("androidEnginePackage").trim().takeIf { it.isNotBlank() } else null
        val effectiveAndroidPkg = when {
            requestedEngine?.lowercase() == "kokoro" -> rawPkg?.takeIf { BraseiroAndroidTtsPolicy.isKokoro(it) } ?: kokoroPkg ?: error("Kokoro/Sherpa não instalado")
            rawPkg != null -> rawPkg
            requestedEngine?.lowercase() == "kokoro" && kokoroPkg != null -> kokoroPkg
            else -> null
        }
        if (effectiveAndroidPkg != null && requestedEngine?.lowercase() != "gemini") {
            check(androidTtsService.ensureEnginePackage(effectiveAndroidPkg.takeIf { it.isNotBlank() })) { "Motor TTS local indisponível" }
        }
        val packageChanged = effectiveAndroidPkg != null && effectiveAndroidPkg != secretStore.androidTtsEnginePackage()
        val selectedAndroidVoice = if (packageChanged) "" else if (payload.has("androidVoice")) payload.optString("androidVoice") else null
        if (effectiveAndroidPkg != null && requestedEngine?.lowercase() != "gemini") androidTtsService.validateVoice(selectedAndroidVoice)
        secretStore.savePublicSettings(
            textModel = payload.optString("textModel").takeIf { it.isNotBlank() },
            ttsModel = payload.optString("ttsModel").takeIf { it.isNotBlank() },
            voice = payload.optString("voice").takeIf { it.isNotBlank() },
            language = payload.optString("language").takeIf { it.isNotBlank() },
            engine = requestedEngine,
            androidVoice = selectedAndroidVoice,
            androidEnginePackage = effectiveAndroidPkg,
            voiceProfile = if (payload.has("voiceProfile")) payload.optString("voiceProfile") else null,
            voiceStyle = if (payload.has("voiceStyle")) payload.optString("voiceStyle") else null,
            ttsSpeed = if (payload.has("ttsSpeed")) payload.optDouble("ttsSpeed", 1.0).toFloat() else null,
            vocalMode = if (payload.has("vocalMode")) payload.optString("vocalMode") else null,
            stripVocalTags = if (payload.has("stripVocalTags")) payload.optBoolean("stripVocalTags", true) else null,
        )
        val key = secretStore.apiKey()
        val configured = gateway.configure(
            apiKey = key,
            model = secretStore.textModel(),
            ragDbPath = File(context.filesDir, "barbara-rag.sqlite3").absolutePath,
            useGemini = key != null,
        )
        coreStatus.put("geminiConfigured", key != null).put("configured", configured)
        runCatching { ensurePlatformReadyForTurn() }
            .onFailure { coreStatus.put("platformRecoveryError", it.message ?: it.javaClass.simpleName) }
        geminiSettings()
    }

    fun saveGeminiApiKeyNative(apiKey: String): JSONObject = synchronized(canonicalTurnLock) {
        secretStore.setApiKey(apiKey)
        val configured = gateway.configure(
            apiKey = secretStore.apiKey(),
            model = secretStore.textModel(),
            ragDbPath = File(context.filesDir, "barbara-rag.sqlite3").absolutePath,
            useGemini = true,
        )
        coreStatus.put("geminiConfigured", true).put("configured", configured)
        runCatching { ensurePlatformReadyForTurn() }
            .onFailure { coreStatus.put("platformRecoveryError", it.message ?: it.javaClass.simpleName) }
        geminiSettings()
    }

    fun clearGeminiApiKeyNative(): JSONObject = synchronized(canonicalTurnLock) {
        secretStore.clearApiKey()
        val configured = gateway.configure(
            apiKey = null,
            model = secretStore.textModel(),
            ragDbPath = File(context.filesDir, "barbara-rag.sqlite3").absolutePath,
            useGemini = false,
        )
        ttsService.stop()
        androidTtsService.stop()
        coreStatus.put("geminiConfigured", false).put("configured", configured)
        geminiSettings()
    }

    fun speakGeminiTts(payload: JSONObject): JSONObject {
        val text = payload.optString("text")
        val style = payload.optString("style").takeIf { it.isNotBlank() } ?: secretStore.voiceStyle()
        val profile = payload.optString("voiceProfile").takeIf { it.isNotBlank() } ?: secretStore.voiceProfile()
        val speed = when {
            payload.has("speed") -> payload.optDouble("speed", secretStore.ttsSpeed().toDouble()).toFloat()
            payload.has("ttsSpeed") -> payload.optDouble("ttsSpeed", secretStore.ttsSpeed().toDouble()).toFloat()
            else -> secretStore.ttsSpeed()
        }
        val stripTags = if (payload.has("stripVocalTags")) payload.optBoolean("stripVocalTags", true) else secretStore.stripVocalTags()
        val maxChunkChars = payload.optInt("maxChunkChars", 650)
        val requested = payload.optString("engine").takeIf { it.isNotBlank() } ?: secretStore.ttsEngine()
        val explicitEnginePkg = if (payload.has("androidEnginePackage")) payload.optString("androidEnginePackage").trim().takeIf { it.isNotBlank() } else null
        val kokoroPkg = androidTtsService.detectKokoroPackage()
        val preferredEnginePkg = explicitEnginePkg ?: secretStore.androidTtsEnginePackage().takeIf { it.isNotBlank() } ?: kokoroPkg
        return when (requested.lowercase()) {
            "gemini" -> {
                androidTtsService.stop()
                ttsService.speakAsync(text, style, profile, speed, stripTags).put("engine", "gemini")
            }
            "kokoro" -> {
                val exact = explicitEnginePkg ?: kokoroPkg ?: error("Braseiro Kokoro/Sherpa não está instalado. Escolha um motor local instalado nas configurações.")
                require(androidTtsService.isKokoroEngine(exact)) { "O pacote selecionado não é o Kokoro/Sherpa do Forbidden Lands" }
                ttsService.stop()
                androidTtsService.speakAsync(text, secretStore.androidTtsVoice(), secretStore.ttsLanguage(), style, speed, stripTags, exact, maxChunkChars)
            }
            "android" -> {
                ttsService.stop()
                val targetPkg = explicitEnginePkg ?: secretStore.androidTtsEnginePackage().takeIf { it.isNotBlank() }
                androidTtsService.speakAsync(text, secretStore.androidTtsVoice(), secretStore.ttsLanguage(), style, speed, stripTags, targetPkg, maxChunkChars)
            }
            else -> {
                ttsService.stop()
                androidTtsService.speakAsync(text, secretStore.androidTtsVoice(), secretStore.ttsLanguage(), style, speed, stripTags, explicitEnginePkg ?: secretStore.androidTtsEnginePackage().takeIf { it.isNotBlank() }, maxChunkChars)
            }
        }
    }

    fun stopGeminiTts(): JSONObject {
        val android = androidTtsService.stop()
        val gemini = ttsService.stop()
        val isInterrupted = android.optBoolean("interrupted", false) || gemini.optBoolean("interrupted", false)
        val wasActive = android.optBoolean("wasActive", false) || gemini.optBoolean("wasActive", false)
        return JSONObject()
            .put("ok", true)
            .put("interrupted", isInterrupted)
            .put("wasActive", wasActive)
            .put("speakingAfterStop", false)
            .put("interruptedAtChunk", android.optInt("interruptedAtChunk", 1))
            .put("android", android)
            .put("gemini", gemini)
    }

    fun close() {
        ttsService.close()
        androidTtsService.close()
    }

    /**
     * Copia PDFs escolhidos pelo usuário (inclusive pelo provedor Google Drive do SAF),
     * registra SHA-256/proveniência e só então monta/indexa o corpus no RAG do World ativo.
     * O runtime nunca lê uma pasta remota silenciosamente e nunca depende do Drive em jogo.
     */
    fun importRuleDocuments(uris: List<Uri>): JSONObject = synchronized(canonicalTurnLock) {
        require(uris.isNotEmpty() && uris.size <= 32) { "Selecione entre 1 e 32 PDFs" }
        val root = File(context.filesDir, "barbara-rule-corpus/cyberpunk-red-user").apply { mkdirs() }
        val corpus = File(root, "documents").apply { mkdirs() }
        val manifestFile = File(root, "source_manifest.json")
        val manifest = if (manifestFile.exists()) runCatching { JSONObject(manifestFile.readText()) }.getOrNull() ?: JSONObject() else JSONObject()
        val sources = manifest.optJSONObject("sources") ?: JSONObject().also { manifest.put("sources", it) }
        val imported = JSONArray()
        val limit = 256L * 1024L * 1024L
        for (uri in uris) {
            var displayName = "manual.pdf"
            var declaredSize = -1L
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    displayName = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: displayName
                    declaredSize = if (cursor.isNull(1)) -1L else cursor.getLong(1)
                }
            }
            require(displayName.lowercase().endsWith(".pdf")) { "Apenas PDFs podem entrar no corpus de regras: $displayName" }
            require(declaredSize < 0 || declaredSize <= limit) { "PDF excede 256 MB: $displayName" }
            val safeName = displayName.removeSuffix(".pdf").replace(Regex("[^a-zA-Z0-9._-]+"), "_").take(80).ifBlank { "manual" }
            val temporary = File(root, ".import-${UUID.randomUUID()}.tmp")
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Não foi possível abrir $displayName" }
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        require(total <= limit) { "PDF excede 256 MB: $displayName" }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            require(total > 4) { "PDF vazio ou inválido: $displayName" }
            val pdfMagic = temporary.inputStream().use { input -> ByteArray(5).also { require(input.read(it) == 5) } }
            require(pdfMagic.toString(Charsets.US_ASCII) == "%PDF-") { "Arquivo selecionado não contém assinatura PDF válida: $displayName" }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val target = File(corpus, "${sha256.take(16)}_$safeName.pdf")
            if (target.exists()) temporary.delete()
            else require(temporary.renameTo(target)) { "Falha ao finalizar importação de $displayName" }
            sources.put(sha256, JSONObject()
                .put("displayName", displayName)
                .put("localName", target.name)
                .put("sha256", sha256)
                .put("size", total)
                .put("importedAtEpochMs", System.currentTimeMillis())
                .put("provenance", "android-storage-access-framework"))
            imported.put(JSONObject().put("displayName", displayName).put("sha256", sha256).put("size", total))
        }
        manifest.put("schema", "barbara-rule-corpus-manifest-v1")
            .put("systemId", SYSTEM_ID)
            .put("namespace", "cyberpunk-red/manuals/user")
            .put("updatedAtEpochMs", System.currentTimeMillis())
        manifestFile.writeText(manifest.toString(2))
        val revisionDigest = MessageDigest.getInstance("SHA-256")
        corpus.listFiles { file -> file.isFile && file.extension.lowercase() == "pdf" }
            ?.sortedBy { it.name }
            ?.forEach { revisionDigest.update("${it.name}:${it.length()}\n".toByteArray()) }
        val revision = revisionDigest.digest().joinToString("") { "%02x".format(it) }
        val indexed = gateway.importRuleCorpus(
            activeWorldId(), corpus.absolutePath, "cyberpunk-red/manuals/user", revision,
        )
        JSONObject()
            .put("ok", indexed.optBoolean("ok", false))
            .put("imported", imported)
            .put("revision", revision)
            .put("index", indexed)
    }

    fun ruleCorpusStatus(): JSONObject = gateway.ruleCorpusStatus(activeWorldId())

    /** Exporta somente por SAF; o manifesto privado nunca é devolvido à WebView. */
    fun exportRuleSourceManifest(uri: Uri): JSONObject = synchronized(canonicalTurnLock) {
        val manifestFile = File(context.filesDir, "barbara-rule-corpus/cyberpunk-red-user/source_manifest.json")
        require(manifestFile.isFile) { "Nenhum manifesto de fontes foi criado. Importe PDFs primeiro." }
        val manifest = JSONObject(manifestFile.readText())
        require(manifest.optString("schema") == "barbara-rule-corpus-manifest-v1") { "Manifesto de fontes inválido." }
        val bytes = manifest.toString(2).toByteArray(Charsets.UTF_8)
        context.contentResolver.openOutputStream(uri, "wt").use { output ->
            requireNotNull(output) { "Não foi possível abrir o destino do manifesto." }
            output.write(bytes)
            output.flush()
        }
        JSONObject()
            .put("ok", true)
            .put("schema", manifest.getString("schema"))
            .put("sources", manifest.optJSONObject("sources")?.length() ?: 0)
            .put("bytes", bytes.size)
            .put("exportedBy", "android-storage-access-framework")
    }

    /**
     * Commits a typed resolution through BarbaraPlatform. This is the only general
     * canonical mutation path used by the Android host. The Room row is updated only
     * after Barbara's durable CAS succeeds, and is therefore a rebuildable UI projection.
     */
    private fun canonicalTurn(request: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        // Recover from partial startup before every canonical mutation. configurePlatform is
        // idempotent for an existing platform root and is the authoritative fix for
        // `barbara_platform_not_configured` observed on a real Android device.
        ensurePlatformReadyForTurn()
        if (request.has("resolution") && !request.has("resume_action_id")) {
            gateway.commitTypedResolution(activeWorldId(), request)
        } else {
            gateway.platformTurn(activeWorldId(), request)
        }
    }

    private fun canonicalCharacterKey(characterId: String): String =
        UUID.nameUUIDFromBytes(characterId.toByteArray(Charsets.UTF_8)).toString()

    private val weaponMagazines = mapOf(
        "mediumPistol" to 12, "airPistol" to 12, "heavyPistol" to 8, "veryHeavyPistol" to 8,
        "smg" to 30, "heavySmg" to 40, "shotgun" to 4, "assaultRifle" to 25, "sniperRifle" to 4,
        "bow" to 1, "grenadeLauncher" to 2, "rocketLauncher" to 1,
    )

    private fun weaponMagazine(character: JSONObject, weaponId: String): Int {
        val baseId = weaponId.substringBefore("::bc-mode-")
        weaponMagazines[baseId]?.let { return it }
        val item = equipmentItem(baseId, character) ?: return 0
        val direct = when {
            item.has("magazine") -> item.optInt("magazine", 0)
            item.has("mag") -> item.optInt("mag", 0)
            else -> -1
        }
        if (direct >= 0) return direct
        val runtime = item.optJSONObject("runtimeWeapon")
        if (runtime != null) return runtime.optInt("mag", runtime.optInt("magazine", 0))
        val modes = item.optJSONArray("modes")
        if (modes != null && modes.length() > 0) {
            val suffix = Regex("::bc-mode-(\\d+)$").find(weaponId)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            val mode = modes.optJSONObject(suffix.coerceIn(0, modes.length() - 1))
            if (mode != null) return mode.optInt("magazine", mode.optInt("mag", 0))
        }
        return 0
    }

    private fun combatPlayer(character: JSONObject): JSONObject =
        character.optJSONObject("combatState")?.optJSONObject("player") ?: JSONObject()

    private fun combatFlow(character: JSONObject): JSONObject =
        character.optJSONObject("combatState")?.optJSONObject("flow") ?: JSONObject()

    private fun combatAmmo(character: JSONObject, weaponId: String): Int {
        val capacity = weaponMagazine(character, weaponId)
        return character.optJSONObject("combatState")?.optJSONObject("ammo")?.optInt(weaponId, capacity) ?: capacity
    }

    private fun inventoryAmmo(character: JSONObject, ammoItemId: String): Int {
        require(ammoItemId.matches(Regex("ammo[A-Za-z0-9_-]{1,80}"))) { "ID de munição inválido" }
        val inventory = character.optJSONArray("inventory") ?: JSONArray()
        return (0 until inventory.length()).sumOf { index ->
            inventory.optJSONObject(index)?.takeIf { it.optString("itemId") == ammoItemId }?.optInt("quantity", 0) ?: 0
        }
    }

    private fun inventoryQuantity(character: JSONObject, itemId: String): Int {
        val inventory = character.optJSONArray("inventory") ?: JSONArray()
        return (0 until inventory.length()).sumOf { index ->
            inventory.optJSONObject(index)?.takeIf { it.optString("itemId") == itemId }?.optInt("quantity", 0) ?: 0
        }
    }

    private fun priceCategoryRank(price: Int): Int = when {
        price <= 10 -> 1
        price <= 20 -> 2
        price <= 50 -> 3
        price <= 100 -> 4
        price <= 500 -> 5
        price <= 1000 -> 6
        price <= 5000 -> 7
        else -> 8
    }

    private fun fixerReachRank(rank: Int, nightMarketActive: Boolean): Int = when {
        rank < 1 -> 4
        rank <= 2 -> 2
        rank <= 4 -> 5
        rank <= 6 -> if (nightMarketActive) 8 else 5
        rank <= 8 -> 6
        rank == 9 -> 7
        else -> 8
    }

    private fun validateEconomyTransition(previous: JSONObject, next: JSONObject, action: String, evidence: JSONObject) {
        require(action in setOf("buy_item", "sell_item")) { "Ação econômica não suportada" }
        val itemId = evidence.getString("itemId")
        val item = equipmentItem(itemId, previous) ?: error("Item fora dos catálogos Core/suplementares validados")
        val quantity = evidence.optInt("quantity", 1)
        require(quantity in 1..100) { "Quantidade econômica inválida" }
        val unitPrice = item.optInt("price", -1)
        require(unitPrice >= 0 && evidence.getInt("unitPrice") == unitPrice) { "Preço unitário divergente do catálogo" }
        val beforeEconomy = previous.optJSONObject("economy") ?: JSONObject()
        val afterEconomy = next.optJSONObject("economy") ?: JSONObject()
        val beforeBudget = beforeEconomy.optInt("equipmentBudget", 0)
        val beforeCash = beforeEconomy.optInt("eurobucks", 0)
        val afterBudget = afterEconomy.optInt("equipmentBudget", 0)
        val afterCash = afterEconomy.optInt("eurobucks", 0)
        val unitQuantity = maxOf(1, item.optInt("quantity", 1))
        if (action == "sell_item") {
            require(!evidence.optBoolean("haggle", false)) { "Haggle exige resolução oposta canônica separada" }
            require(evidence.optInt("unitQuantity", -1) == unitQuantity) { "Unidade comercial divergente" }
            val removeQuantity = unitQuantity * quantity
            require(evidence.optInt("removeQuantity", -1) == removeQuantity) { "Quantidade de venda divergente" }
            val total = unitPrice * quantity
            require(evidence.getInt("total") == total) { "Total da venda divergente do Market Price" }
            require(inventoryQuantity(previous, itemId) >= removeQuantity) { "Quantidade possuída insuficiente" }
            val beforeInventory = previous.optJSONArray("inventory") ?: JSONArray()
            for (index in 0 until beforeInventory.length()) {
                val row = beforeInventory.optJSONObject(index) ?: continue
                if (row.optString("itemId") == itemId) require(!row.optBoolean("equipped", false)) { "Item equipado deve ser desequipado antes da venda" }
            }
            require(afterBudget == beforeBudget) { "Venda não altera orçamento inicial" }
            require(afterCash == beforeCash + total) { "Crédito da venda divergente" }
            require(inventoryQuantity(next, itemId) == inventoryQuantity(previous, itemId) - removeQuantity) { "Quantidade vendida divergente" }
            return
        }
        val total = unitPrice * quantity
        require(evidence.getInt("total") == total) { "Total da compra divergente" }
        require(evidence.optInt("categoryRank", -1) == priceCategoryRank(unitPrice)) { "Categoria de preço divergente" }
        when (evidence.getString("currencySource")) {
            "equipmentBudget" -> {
                require(beforeBudget >= total) { "Orçamento inicial insuficiente" }
                require(afterBudget == beforeBudget - total && afterCash == beforeCash) { "Débito do orçamento divergente" }
            }
            "eurobucks" -> {
                require(beforeBudget < total) { "Orçamento inicial disponível deve ser usado primeiro" }
                require(beforeCash >= total) { "Eurobucks insuficientes" }
                val categoryRank = priceCategoryRank(unitPrice)
                val roleRank = CpredRoleAdvancement.rankOf(previous,"fixer")
                val nightMarket = previous.optJSONObject("campaignState")?.optJSONObject("market")?.optBoolean("nightMarketActive", false) ?: false
                val maxRank = fixerReachRank(roleRank,nightMarket)
                require(categoryRank <= maxRank) { "Acesso de mercado insuficiente" }
                require(afterCash == beforeCash - total && afterBudget == beforeBudget) { "Débito de eurobucks divergente" }
            }
            else -> error("Fonte de pagamento inválida")
        }
        require(inventoryQuantity(next, itemId) == inventoryQuantity(previous, itemId) + unitQuantity * quantity) { "Quantidade adquirida divergente" }
    }

    private fun npcCombatant(character: JSONObject, targetKey: String): JSONObject =
        character.optJSONObject("campaignState")?.optJSONObject("npcCombat")?.optJSONObject(targetKey) ?: JSONObject()

    private fun sceneCover(character: JSONObject, sceneId: String, coverId: String): JSONObject =
        character.optJSONObject("campaignState")?.optJSONObject("sceneCover")?.optJSONObject(sceneId)?.optJSONObject(coverId) ?: JSONObject()

    private fun netArchitecture(character: JSONObject, key: String): JSONObject =
        character.optJSONObject("campaignState")?.optJSONObject("netArchitectures")?.optJSONObject(key) ?: JSONObject()

    private fun vehicle(character: JSONObject, vehicleId: String): JSONObject =
        character.optJSONObject("campaignState")?.optJSONObject("vehicles")?.optJSONObject(vehicleId) ?: JSONObject()

    private fun validateVehicleTransition(previous: JSONObject, next: JSONObject, action: String, evidence: JSONObject) {
        require(action in setOf("vehicle_select", "vehicle_drive", "vehicle_maneuver", "vehicle_ram")) { "Ação de veículo não suportada" }
        val vehicleId = evidence.getString("vehicleId")
        val before = vehicle(previous, vehicleId)
        val after = vehicle(next, vehicleId)
        require(after.length() > 0 && after.optInt("sdp", -1) in 0..after.optInt("maxSdp", -1)) { "Estado do veículo inválido" }
        if (before.length() > 0) require(after.optInt("maxSdp", 0) == before.optInt("maxSdp", 0)) { "SDP máximo do veículo é imutável" }
        if (action == "vehicle_drive") {
            if (before.length() > 0) require(after.optInt("sdp", 0) == before.optInt("sdp", 0)) { "Condução básica não altera SDP" }
            require(after.optBoolean("lostControl", false) == !evidence.getBoolean("success")) { "Resultado de controle divergente" }
            if (evidence.optBoolean("consumesAction", false) && combatFlow(previous).optBoolean("active", false)) require(combatFlow(next).optBoolean("playerActionUsed", false)) { "Condução DV10 deve consumir Ação" }
        }
        if (action == "vehicle_maneuver") {
            require(evidence.getInt("dv") in setOf(13, 17)) { "DV de manobra inválida" }
            require(after.optBoolean("lostControl", false) == !evidence.getBoolean("success")) { "Falha de manobra deve perder controle" }
            if (combatFlow(previous).optBoolean("active", false)) require(combatFlow(next).optBoolean("playerActionUsed", false)) { "Manobra deve consumir Ação" }
        }
        if (action == "vehicle_ram") {
            val damage = evidence.getInt("damage")
            require(damage in 0..36) { "Dano de atropelamento inválido" }
            require(evidence.getInt("sdpAfter") == maxOf(0, evidence.getInt("sdpBefore") - damage)) { "SDP pós-colisão divergente" }
            require(after.optInt("sdp", -1) == evidence.getInt("sdpAfter")) { "SDP persistido divergente" }
            val targetKey = evidence.getString("targetKey")
            val target = npcCombatant(next, targetKey)
            require(target.length() > 0 && target.optInt("hp", Int.MIN_VALUE) == evidence.getInt("targetHpAfter")) { "HP do atropelado divergente" }
            require(evidence.getInt("targetHpAfter") == evidence.getInt("targetHpBefore") - damage) { "Dano do atropelado divergente" }
        }
    }

    private fun streetDrugActive(character: JSONObject, drugId: String): Boolean {
        val campaign = character.optJSONObject("campaignState") ?: return false
        val clock = campaign.optJSONObject("worldClock") ?: JSONObject()
        val nowMinute = if (clock.has("elapsedMinutes")) clock.optLong("elapsedMinutes", 0L) else clock.optLong("elapsedSeconds", 0L) / 60L
        val active = campaign.optJSONObject("streetDrugs")?.optJSONArray("active") ?: return false
        for (i in 0 until active.length()) {
            val row = active.optJSONObject(i) ?: continue
            if (row.optString("drugId") == drugId && row.optLong("expiresAtMinute", 0L) > nowMinute) return true
        }
        return false
    }

    private fun validateNetrunTransition(previous: JSONObject, next: JSONObject, action: String, evidence: JSONObject) {
        val allowed = setOf("net_new_turn", "net_jack", "net_scanner", "net_pathfinder", "net_backdoor", "net_eye_dee", "net_control", "net_zap", "net_slide", "net_cloak", "net_virus", "net_advance", "net_sixgun_extra_action")
        require(action in allowed) { "NET Action não suportada" }
        val rank = CpredRoleAdvancement.rankOf(previous,"netrunner")
        require(rank in 1..10 && CpredRoleAdvancement.rankOf(next,"netrunner") == rank) { "Grau de Interface inválido" }
        val key = evidence.getString("architectureKey")
        val before = netArchitecture(previous, key)
        val after = netArchitecture(next, key)
        require(after.length() > 0) { "NET Architecture ausente" }
        val actionsBefore = if (before.length() > 0) before.optInt("actionsUsed", 0) else evidence.getInt("actionsBefore")
        val actionsAfter = after.optInt("actionsUsed", -1)
        val actionsMax = after.optInt("actionsMax", 0)
        val sixgunActive = streetDrugActive(next, "sixgun")
        val sixgunBoostedThisTurn = sixgunActive && after.optInt("sixgunExtraActionTurn", -1) == after.optInt("turn", -2)
        val baseBudget = when (rank) { in 1..3 -> 2; in 4..6 -> 3; in 7..9 -> 4; else -> 5 }
        val disconnect = action == "net_jack" && before.optBoolean("jackedIn",false) && !after.optBoolean("jackedIn",false)
        require(CpredNetStateGuard.validBudget(actionsAfter,actionsMax,baseBudget,sixgunBoostedThisTurn,disconnect)) { "Orçamento de NET Actions inválido" }
        if (disconnect) {
            require(before.optInt("actionsUsed",0) < before.optInt("actionsMax",0)) { "Jack Out exige NET Action disponível" }
            require(before.optInt("safeJackOutLockedUntilTurn",0) <= before.optInt("turn",1)) { "Jack Out bloqueado" }
        } else if (action == "net_new_turn") {
            require(actionsAfter == 0 && evidence.getInt("turnAfter") > evidence.getInt("turnBefore")) { "Novo turno NET inválido" }
            if(before.length()>0) require(CpredNetStateGuard.validTurn(before.optInt("turn",1),after.optInt("turn",0),evidence.getInt("turnBefore"),evidence.getInt("turnAfter"))) { "Novo turno NET não corresponde ao estado persistido" }
        } else if (action == "net_advance" || action == "net_scanner") {
            require(actionsAfter == actionsBefore) { if (action == "net_scanner") "Scanner usa Meat Action, não NET Action" else "Movimento entre floors não consome NET Action" }
            if (action == "net_scanner" && evidence.optBoolean("consumesMeatAction", false) && combatFlow(previous).optBoolean("active", false)) {
                require(!combatFlow(previous).optBoolean("playerActionUsed", false) && combatFlow(next).optBoolean("playerActionUsed", false)) { "Scanner deve consumir Meat Action em combate" }
            }
        } else if (action == "net_sixgun_extra_action") {
            require(sixgunActive && before.optBoolean("jackedIn", false) && after.optBoolean("jackedIn", false)) { "Sixgun exige efeito primário ativo e Jack In" }
            require(actionsAfter == actionsBefore) { "Sixgun não consome NET Action para conceder a ação extra" }
            val beforeMax = before.optInt("actionsMax", 0)
            require(beforeMax in 2..5 && actionsMax == beforeMax + 1) { "Bônus de NET Action de Sixgun divergente" }
            val turn = after.optInt("turn", 0)
            require(turn > 0 && before.optInt("sixgunExtraActionTurn", -1) != turn && after.optInt("sixgunExtraActionTurn", -1) == turn) { "Sixgun só pode ser usado uma vez por Turno NET" }
            val humanityBefore = previous.optJSONObject("derived")?.optInt("humanity", Int.MIN_VALUE) ?: Int.MIN_VALUE
            val humanityAfter = next.optJSONObject("derived")?.optInt("humanity", Int.MIN_VALUE) ?: Int.MIN_VALUE
            require(humanityBefore > 0 && humanityAfter == humanityBefore - 1) { "Custo de Humanity de Sixgun divergente" }
            require(evidence.optInt("humanityCost", 0) == 1 && evidence.optInt("humanityBefore", Int.MIN_VALUE) == humanityBefore && evidence.optInt("humanityAfter", Int.MIN_VALUE) == humanityAfter) { "Evidência de Humanity de Sixgun divergente" }
            require(evidence.optInt("actionsMaxBefore", -1) == beforeMax && evidence.optInt("actionsMaxAfter", -1) == actionsMax) { "Evidência de NET Actions de Sixgun divergente" }
        } else {
            require(actionsAfter == actionsBefore + 1) { "Consumo de NET Action divergente" }
        }
        val floors = after.optJSONArray("floors") ?: JSONArray()
        val floor = after.optInt("currentFloor", -1)
        require(floors.length() in 2..30 && floor in 0 until floors.length()) { "Floor NET inválido" }
        if (disconnect) require(floor == 0) { "Jack Out deve retornar à entrada" }
        else {
            val fBefore = evidence.getInt("floorBefore")
            val fAfter = evidence.getInt("floorAfter")
            require(fAfter == floor && (before.length() == 0 || fBefore == before.optInt("currentFloor",-1))) { "Evidência NET não corresponde à posição persistida" }
            if (before.length() == 0 && after.optString("sourceArchitectureId").startsWith("ssp_net_")) {
                require(floor == 0 && floors.optJSONObject(0)?.optString("nodeId") == "f1") { "Single Shot Pack deve iniciar pelo ponto de acesso" }
            }
            val beforeEdges = if (before.length() > 0) before.optJSONArray("edges") else after.optJSONArray("edges")
            val afterEdges = after.optJSONArray("edges")
            if (before.length() > 0 && beforeEdges != null) {
                require(afterEdges != null && beforeEdges.toString() == afterEdges.toString()) { "Grafo da arquitetura NET não pode ser alterado pelo cliente" }
                val persistedFloors = before.optJSONArray("floors") ?: error("Grafo NET sem posições")
                require(persistedFloors.length() == floors.length()) { "Número de posições NET alterado" }
                for (i in 0 until floors.length()) {
                    val a = persistedFloors.getJSONObject(i); val b = floors.getJSONObject(i)
                    for (k in listOf("nodeId","type","dv","id")) require(a.opt(k)?.toString() == b.opt(k)?.toString()) { "Identidade NET alterada: $k" }
                }
            }
            val edges = beforeEdges
            if (edges != null && edges.length() > 0 && fAfter != fBefore) {
                val beforeFloors = before.optJSONArray("floors") ?: floors
                val beforeNode = beforeFloors.optJSONObject(fBefore)
                val afterBeforeNode = floors.optJSONObject(fBefore)
                val afterNode = floors.optJSONObject(fAfter)
                val bId = beforeNode?.optString("nodeId", "") ?: ""
                val aId = afterNode?.optString("nodeId", "") ?: ""
                var connected = false
                var isForward = false
                for (ei in 0 until edges.length()) {
                    val edge = edges.optJSONArray(ei) ?: continue
                    val u = edge.optString(0, "")
                    val v = edge.optString(1, "")
                    if (u == bId && v == aId) { connected = true; isForward = true; break }
                    if (u == aId && v == bId) { connected = true; break }
                }
                require(connected) { "Salto para posição não conectada na arquitetura NET" }
                if (isForward && beforeNode != null) {
                    val bType = beforeNode.optString("type", "")
                    if (bType == "password") {
                        val cleared = if (action == "net_backdoor") (afterBeforeNode?.optBoolean("passed", false) == true) else beforeNode.optBoolean("passed", false)
                        require(cleared) { "Password não superado bloqueia avanço NET" }
                    }
                    if (bType == "blackIce") {
                        val iceCheckNode = if (action in setOf("net_zap", "net_slide")) afterBeforeNode else beforeNode
                        val ices = iceCheckNode?.optJSONArray("iceInstances")
                        val cleared = if (ices != null && ices.length() > 0) {
                            (0 until ices.length()).all { idx ->
                                val x = ices.optJSONObject(idx)
                                x != null && (x.optInt("rez", 0) <= 0 || x.optBoolean("slid", false) || x.optBoolean("stealthBypassed", false))
                            }
                        } else {
                            iceCheckNode != null && (iceCheckNode.optInt("rez", 0) <= 0 || iceCheckNode.optBoolean("slid", false) || iceCheckNode.optBoolean("stealthBypassed", false))
                        }
                        require(cleared) { "Black ICE ativo bloqueia avanço NET" }
                    }
                }
            } else {
                require(kotlin.math.abs(fAfter - fBefore) <= 1) { "Salto de floor inválido" }
            }
        }
        if(action=="net_advance" && before.optInt("depthLockedUntilTurn",0)>before.optInt("turn",1))
            require(floor==before.optInt("currentFloor",0)) { "Movimento NET bloqueado" }
        if (action == "net_virus") {
            require(evidence.getInt("dv") in 6..30 && evidence.getInt("requiredActions") in 1..10 && evidence.getString("effect").isNotBlank()) { "Parâmetros do Virus inválidos" }
        }
    }

    // Operational R4.31+: character/VTT time is a projection of Motor Barbara's
    // canonical state.game_time.elapsed_seconds. Device wall-clock time is never authority.
    private val streetDrugDurations = mapOf(
        "black_lace" to 1440, "blue_glass" to 240, "boost" to 1440, "smash" to 240, "synthcoke" to 240,
        "berserker" to 10, "prime_time" to 240, "sixgun" to 240, "timewarp" to 1,
    )
    private val streetDrugSecondaryDv = mapOf(
        "black_lace" to 17, "blue_glass" to 15, "boost" to 17, "smash" to 15, "synthcoke" to 15,
        "berserker" to 17, "prime_time" to 17, "sixgun" to 17, "timewarp" to 17,
    )
    private val smashSkills = listOf("dance", "contortionist", "conversation", "human_perception", "persuasion", "acting")

    private fun normalizedWorldClock(character: JSONObject): JSONObject {
        val campaign = campaignStateOf(character)
        val source = campaign.optJSONObject("worldClock") ?: JSONObject()
        val seconds = when {
            source.has("elapsedSeconds") -> source.optLong("elapsedSeconds", 0L)
            else -> source.optLong("elapsedMinutes", 0L) * 60L + source.optLong("subMinuteSeconds", 0L)
        }.coerceAtLeast(0L)
        val elapsedMinutes = seconds / 60L
        val out = JSONObject()
            .put("epoch", source.optString("epoch", "campaign-start").ifBlank { "campaign-start" })
            .put("elapsedSeconds", seconds)
            .put("elapsedMinutes", elapsedMinutes)
            .put("subMinuteSeconds", seconds % 60L)
            .put("day", (seconds / 86400L) + 1L)
            .put("minuteOfDay", elapsedMinutes % 1440L)
            .put("secondOfMinute", seconds % 60L)
            .put("source", "motor-barbara-game-time")
        campaign.put("worldClock", out)
        return out
    }

    private fun clockAtElapsedSeconds(clock: JSONObject, secondsRaw: Long): JSONObject {
        val seconds = secondsRaw.coerceAtLeast(0L)
        val elapsedMinutes = seconds / 60L
        return JSONObject()
            .put("epoch", clock.optString("epoch", "campaign-start").ifBlank { "campaign-start" })
            .put("elapsedSeconds", seconds)
            .put("elapsedMinutes", elapsedMinutes)
            .put("subMinuteSeconds", seconds % 60L)
            .put("day", (seconds / 86400L) + 1L)
            .put("minuteOfDay", elapsedMinutes % 1440L)
            .put("secondOfMinute", seconds % 60L)
            .put("source", "motor-barbara-game-time")
    }

    private fun canonicalGameTimeSeconds(committed: JSONObject): Long? {
        val gameTime = committed.optJSONObject("state")?.optJSONObject("game_time") ?: return null
        val raw = gameTime.optDouble("elapsed_seconds", Double.NaN)
        if (!raw.isFinite() || raw < 0.0) return null
        return kotlin.math.floor(raw).toLong()
    }

    private fun rollCriticalD10(): JSONObject {
        fun d10(): Int = kotlin.random.Random.nextInt(1, 11)
        val natural = d10()
        val extra = if (natural == 1 || natural == 10) d10() else 0
        val total = when (natural) { 10 -> natural + extra; 1 -> natural - extra; else -> natural }
        return JSONObject().put("natural", natural).put("extra", extra).put("total", total)
            .put("critical", when (natural) { 10 -> "success"; 1 -> "failure"; else -> JSONObject.NULL })
    }

    private fun recomputeStreetDrugModifiers(character: JSONObject, nowMinute: Long): JSONObject {
        val campaign = campaignStateOf(character)
        val state = campaign.optJSONObject("streetDrugs") ?: JSONObject().also { campaign.put("streetDrugs", it) }
        val active = state.optJSONArray("active") ?: JSONArray().also { state.put("active", it) }
        val addictions = state.optJSONObject("addictions") ?: JSONObject().also { state.put("addictions", it) }
        val activeIds = mutableSetOf<String>()
        for (i in 0 until active.length()) {
            val row = active.optJSONObject(i) ?: continue
            if (row.optLong("expiresAtMinute", 0L) > nowMinute) activeIds += row.optString("drugId")
        }
        var ref = 0; var intMod = 0; var cool = 0; var will = 0; var move = 0; var initiative = 0; var netSpeed = 0
        val skillMods = JSONObject(); val statMinimums = JSONObject()
        val flags = JSONObject()
            .put("ignoreSeriouslyWounded", false).put("blueGlassFlashout", false)
            .put("blueGlassImmuneToFlashout", false).put("paranoid", false)
            .put("berserkerNoCriticalBonus", false).put("berserkerHalfWoundPenalties", false).put("berserkerHalfFacedownPenalty", false)
            .put("sixgunSafeJackOut", false).put("sixgunExtraNetActionHumanityCost", 0)
        fun addicted(id: String) = addictions.optBoolean(id, false)
        if (addicted("black_lace") && "black_lace" !in activeIds) ref -= 2
        if (addicted("boost")) intMod -= 2
        if (addicted("smash")) smashSkills.forEach { skillMods.put(it, skillMods.optInt(it, 0) - 2) }
        if (addicted("synthcoke") && "synthcoke" !in activeIds) ref -= 2
        if (addicted("blue_glass") && "blue_glass" !in activeIds) flags.put("blueGlassFlashout", true)
        if (addicted("prime_time") && "prime_time" !in activeIds) cool -= 2
        if (addicted("sixgun") && "sixgun" !in activeIds) netSpeed -= 2
        if (addicted("timewarp") && "timewarp" !in activeIds) initiative -= 2
        if ("black_lace" in activeIds) flags.put("ignoreSeriouslyWounded", true)
        if ("boost" in activeIds) intMod += 2
        if ("smash" in activeIds) smashSkills.forEach { skillMods.put(it, skillMods.optInt(it, 0) + 2) }
        if ("synthcoke" in activeIds) { ref += 1; flags.put("paranoid", true) }
        if ("blue_glass" in activeIds) {
            if (addicted("blue_glass")) flags.put("blueGlassImmuneToFlashout", true)
            else flags.put("blueGlassFlashout", true)
        }
        if ("berserker" in activeIds) flags.put("berserkerNoCriticalBonus", true).put("berserkerHalfWoundPenalties", true).put("berserkerHalfFacedownPenalty", true)
        if ("prime_time" in activeIds) { cool += 2; will += 2 }
        if ("sixgun" in activeIds) { ref -= 2; move -= 2; statMinimums.put("REF", 1).put("MOVE", 1); netSpeed += 2; flags.put("sixgunSafeJackOut", true).put("sixgunExtraNetActionHumanityCost", 1) }
        if ("timewarp" in activeIds) initiative += 3
        val statMods = JSONObject().put("REF", ref).put("INT", intMod).put("COOL", cool).put("WILL", will).put("MOVE", move)
        val mods = JSONObject().put("statMods", statMods).put("statMinimums", statMinimums)
            .put("skillMods", skillMods).put("flags", flags).put("initiativeMod", initiative).put("netSpeedMod", netSpeed).put("atMinute", nowMinute)
            .put("activeIds", JSONArray(activeIds.toList().sorted()))
        state.put("modifiers", mods)
        return mods
    }

    private fun expireStreetDrugsForClock(character: JSONObject, nowMinute: Long): JSONArray {
        val campaign = campaignStateOf(character)
        val state = campaign.optJSONObject("streetDrugs") ?: JSONObject().also { campaign.put("streetDrugs", it) }
        val active = state.optJSONArray("active") ?: JSONArray().also { state.put("active", it) }
        val addictions = state.optJSONObject("addictions") ?: JSONObject().also { state.put("addictions", it) }
        val recovery = state.optJSONObject("recovery") ?: JSONObject().also { state.put("recovery", it) }
        val history = state.optJSONArray("history") ?: JSONArray().also { state.put("history", it) }
        val remaining = JSONArray(); val resolutions = JSONArray()
        val stats = character.optJSONObject("stats") ?: JSONObject()
        val skills = character.optJSONObject("skills") ?: JSONObject()
        val will = stats.optInt("WILL", 0); val cyberware = character.optJSONArray("cyberware") ?: JSONArray(); var toxinBinderBonus = 0
        for (j in 0 until cyberware.length()) { val cw = cyberware.optJSONObject(j) ?: continue; val key = (cw.optString("id") + " " + cw.optString("name")).lowercase(); if (cw.optBoolean("installed", true) && (key.contains("toxin_binders") || key.contains("toxin binders"))) { toxinBinderBonus = 2; break } }
        val resist = skills.optInt("resist", 0) + toxinBinderBonus
        val derived = character.optJSONObject("derived") ?: JSONObject().also { character.put("derived", it) }
        var humanity = derived.optInt("humanity", stats.optInt("EMP", 0) * 10)
        val maxHumanity = derived.optInt("maxHumanity", stats.optInt("EMP", 0) * 10).coerceAtLeast(0)
        fun applyNewAddictionConsequences(id: String, resolution: JSONObject) {
            if (id == "berserker") {
                humanity = (humanity - 2).coerceAtLeast(0)
                val combat = character.optJSONObject("combatState") ?: JSONObject().also { character.put("combatState", it) }
                val player = combat.optJSONObject("player") ?: JSONObject().also { combat.put("player", it) }
                player.put("deathSavePenalty", player.optInt("deathSavePenalty", 0) + 1)
                resolution.put("permanentHumanityLoss", 2).put("permanentDeathSavePenalty", 1)
            } else if (id == "prime_time") {
                humanity = (humanity - 1).coerceAtLeast(0)
                resolution.put("permanentHumanityLoss", 1)
            }
        }
        for (i in 0 until active.length()) {
            val course = active.optJSONObject(i) ?: continue
            val expires = course.optLong("expiresAtMinute", Long.MAX_VALUE)
            if (expires > nowMinute) { remaining.put(course); continue }
            val id = course.optString("drugId")
            if (id !in streetDrugSecondaryDv.keys) continue
            val temporaryHumanityLoss = course.optInt("temporaryHumanityLoss", 0).coerceAtLeast(0)
            if (id == "prime_time" && temporaryHumanityLoss > 0) humanity = (humanity + temporaryHumanityLoss).coerceAtMost(maxHumanity)
            if (addictions.optBoolean(id, false)) {
                resolutions.put(JSONObject().put("drugId", id).put("alreadyAddicted", true).put("addicted", true).put("temporaryHumanityReturned", if (id == "prime_time") temporaryHumanityLoss else 0))
                continue
            }
            val recoveryRow = recovery.optJSONObject(id)
            val recoveryUntil = recoveryRow?.optLong("autoFailUntilMinute", 0L) ?: 0L
            if (recoveryUntil > nowMinute) {
                val dv = streetDrugSecondaryDv.getValue(id); addictions.put(id, true)
                val resolution = JSONObject().put("drugId", id).put("dv", dv).put("success", false).put("addicted", true)
                    .put("autoFailAfterTherapy", true).put("recoveryUntilMinute", recoveryUntil).put("temporaryHumanityLoss", temporaryHumanityLoss)
                    .put("temporaryHumanityReturned", if (id == "prime_time") temporaryHumanityLoss else 0)
                applyNewAddictionConsequences(id, resolution); resolutions.put(resolution)
                history.put(JSONObject().put("type", "secondary").put("drugId", id).put("atMinute", nowMinute).put("dv", dv).put("addicted", true).put("autoFailAfterTherapy", true))
                continue
            }
            val roll = rollCriticalD10(); val dv = streetDrugSecondaryDv.getValue(id)
            val total = will + resist + roll.getInt("total"); val addicted = total <= dv
            val resolution = JSONObject().put("drugId", id).put("dv", dv).put("will", will).put("resist", resist)
                .put("roll", roll).put("total", total).put("success", !addicted).put("addicted", addicted)
                .put("temporaryHumanityLoss", temporaryHumanityLoss).put("temporaryHumanityReturned", if (id == "prime_time") temporaryHumanityLoss else 0)
            if (addicted) { addictions.put(id, true); applyNewAddictionConsequences(id, resolution) }
            else if (id == "black_lace") humanity = (humanity + temporaryHumanityLoss).coerceAtMost(maxHumanity)
            resolutions.put(resolution)
            history.put(JSONObject().put("type", "secondary").put("drugId", id).put("atMinute", nowMinute).put("total", total).put("dv", dv).put("addicted", addicted)
                .put("permanentHumanityLoss", resolution.optInt("permanentHumanityLoss", 0)).put("permanentDeathSavePenalty", resolution.optInt("permanentDeathSavePenalty", 0)))
        }
        state.put("active", remaining).put("addictions", addictions).put("history", history)
        derived.put("humanity", humanity)
        recomputeStreetDrugModifiers(character, nowMinute)
        return resolutions
    }

    private fun applyRestHealing(character: JSONObject, fullRestDays: Int): JSONObject {
        val out = JSONObject().put("days", fullRestDays).put("healed", 0)
        if (fullRestDays <= 0) return out
        val player = character.optJSONObject("combatState")?.optJSONObject("player")
        val derived = character.optJSONObject("derived") ?: JSONObject().also { character.put("derived", it) }
        val maxHp = derived.optInt("maxHp", player?.optInt("maxHp", character.optInt("maxHp", 0)) ?: character.optInt("maxHp", 0))
        val hp = derived.optInt("hp", player?.optInt("hp", character.optInt("hp", maxHp)) ?: character.optInt("hp", maxHp))
        val body = character.optJSONObject("stats")?.optInt("BODY", 0) ?: 0
        if (maxHp <= 0 || hp > maxHp || body <= 0) return out.put("reason", "invalid-healing-state")
        if (hp >= maxHp) return out.put("hpAfter", hp).put("reason", "full-hp")
        val stabilized = player?.optBoolean("stabilized", derived.optBoolean("stabilized", false)) ?: derived.optBoolean("stabilized", false)
        if (!stabilized) return out.put("reason", "not-stabilized").put("hpAfter", hp)
        val nextHp = (hp.toLong() + fullRestDays.toLong() * body).coerceAtMost(maxHp.toLong()).toInt()
        val healed = nextHp - hp
        val wound = CpredAdventureDamageMath.woundState(nextHp, maxHp)
        player?.put("hp", nextHp)?.put("woundState", wound)
        derived.put("hp", nextHp).put("woundState", wound).put("stabilized", true)
        character.put("hp", nextHp)
        return out.put("healed", healed).put("hpAfter", nextHp).put("bodyPerDay", body)
    }

    private fun validateStreetDrugAdmin(previous: JSONObject, next: JSONObject, evidence: JSONObject) {
        val id = evidence.optString("drugId")
        val duration = streetDrugDurations[id] ?: error("Street Drug desconhecida")
        require(inventoryQuantity(previous, id) > 0) { "Dose indisponível" }
        require(inventoryQuantity(next, id) == inventoryQuantity(previous, id) - 1) { "Consumo da dose divergente" }
        val beforeClock = normalizedWorldClock(JSONObject(previous.toString()))
        val afterClock = normalizedWorldClock(JSONObject(next.toString()))
        require(beforeClock.optLong("elapsedSeconds") == afterClock.optLong("elapsedSeconds")) { "Administrar droga não avança o relógio" }
        val starts = evidence.optLong("startsAtMinute", -1L)
        val nowMinute = beforeClock.optLong("elapsedMinutes")
        val expires = evidence.optLong("expiresAtMinute", -1L)
        require(starts == nowMinute) { "Início do efeito divergente" }
        val beforeActive = campaignStateOf(JSONObject(previous.toString())).optJSONObject("streetDrugs")?.optJSONArray("active") ?: JSONArray()
        var priorExpiry = -1L
        for (i in 0 until beforeActive.length()) {
            val row = beforeActive.optJSONObject(i) ?: continue
            if (row.optString("drugId") == id && row.optLong("expiresAtMinute", 0L) > starts) priorExpiry = row.optLong("expiresAtMinute")
        }
        val expectedExpiry = (if (priorExpiry > starts) priorExpiry else starts) + duration
        require(expires == expectedExpiry) { "Duração da Street Drug divergente" }
        val loss = evidence.optInt("humanityLoss", 0)
        when (id) {
            "black_lace" -> require(loss in 2..12) { "Humanity Loss de Black Lace inválida" }
            "prime_time" -> require(loss in 4..24) { "Humanity Loss temporária de Prime Time inválida" }
            else -> require(loss == 0) { "Street Drug sem Humanity Loss alterou Humanity" }
        }
        val afterActive = campaignStateOf(JSONObject(next.toString())).optJSONObject("streetDrugs")?.optJSONArray("active") ?: JSONArray()
        require((0 until afterActive.length()).any { i ->
            val row = afterActive.optJSONObject(i)
            row?.optString("drugId") == id && row.optLong("expiresAtMinute", -1L) == expires
        }) { "Curso ativo da Street Drug ausente" }
    }

    private fun syncCharacterClockProjection(characterId: String, canonicalSeconds: Long, originRequestId: String, result: JSONObject): JSONObject? {
        val previousRaw = storedCharacter(characterId) ?: return null
        val character = JSONObject(previousRaw)
        val before = normalizedWorldClock(character)
        val beforeSeconds = before.optLong("elapsedSeconds", 0L)
        if (canonicalSeconds == beforeSeconds) return null
        require(canonicalSeconds >= beforeSeconds) { "Relógio canônico não pode retroceder" }
        val after = clockAtElapsedSeconds(before, canonicalSeconds)
        campaignStateOf(character).put("worldClock", after)
        val drugExpirations = expireStreetDrugsForClock(character, after.optLong("elapsedMinutes"))
        // Natural healing requires an explicit full-rest semantic. Time passage alone is insufficient.
        val rest = result.optJSONObject("rest")
        val restSeconds = if (rest?.optBoolean("fullRest", false) == true) canonicalSeconds - beforeSeconds else 0L
        val healing = applyRestHealing(character, (restSeconds / 86400L).toInt())
        val requestId = "world-clock-projection-${UUID.randomUUID()}"
        val refs = JSONArray().put("motor-barbara://game-time").put("cpred-core-v1.25://street-drugs-pp227-229").put("interface-red-v4://hornets-pharmacy-pp4-5")
        val audit = JSONObject().put("requestId", requestId).put("originRequestId", originRequestId)
            .put("secondsAdvanced", canonicalSeconds - beforeSeconds).put("before", before).put("after", after)
            .put("drugExpirations", drugExpirations).put("healing", healing)
        campaignStateOf(character).put("lastWorldTimeProjection", audit)
        val effects = JSONArray()
            .put(JSONObject().put("type", "player_state_set").put("path", "characters.${canonicalCharacterKey(characterId)}").put("value", character))
            .put(JSONObject().put("type", "player_state_set").put("path", "activeCharacterId").put("value", characterId))
        val committed = canonicalTurn(JSONObject().put("text", "Sincronizar projeção do relógio canônico do Motor Bárbara")
            .put("request_id", requestId).put("mechanical", true).put("importance", "high").put("input_channel", "GM_HELP")
            .put("defer_narrative", true).put("resolution", canonicalResolution(requestId, "world_time", "project", "committed", refs, effects)))
        runBlocking(Dispatchers.IO) { characters.upsert(CyberpunkCharacterEntity(characterId, character.toString(), System.currentTimeMillis())) }
        val committedResult = committed.optJSONObject("result") ?: JSONObject()
        return JSONObject().put("applied", true).put("seconds", canonicalSeconds - beforeSeconds)
            .put("minutes", (canonicalSeconds - beforeSeconds) / 60L).put("before", before).put("after", after)
            .put("drugExpirations", drugExpirations).put("healing", healing)
            .put("stateVersion", committedResult.optLong("state_version", -1L)).put("transactionId", committedResult.optString("transaction_id"))
    }

    private fun backupTier(rank: Int): Int = when {
        rank <= 2 -> 1
        rank <= 4 -> 2
        rank <= 7 -> 3
        rank == 8 -> 4
        rank == 9 -> 5
        else -> 6
    }

    private fun validateRoleAbilityTransition(previous: JSONObject, next: JSONObject, action: String, evidence: JSONObject) {
        val role = previous.optString("role").lowercase()
        val rank = previous.optInt("roleAbilityRank", 0)
        require(rank in 1..10) { "Grau de Função inválido" }
        require(next.optString("role").lowercase() == role && next.optInt("roleAbilityRank", 0) == rank) { "Função/Grau não podem mudar nesta transação" }
        when (action) {
            "solo_combat_awareness_allocate" -> {
                require(role == "solo") { "Combat Awareness exige Solo" }
                val allocation = next.optJSONObject("roleAbilityState")?.optJSONObject("combatAwareness") ?: error("Alocação Combat Awareness ausente")
                val keys = listOf("damageDeflection", "fumbleRecovery", "initiativeReaction", "precisionAttack", "spotWeakness", "threatDetection")
                require(keys.all { allocation.optInt(it, -1) in 0..rank }) { "Pontos de Combat Awareness inválidos" }
                val total = keys.sumOf { allocation.optInt(it, 0) }
                require(total == rank) { "Combat Awareness deve usar exatamente o Rank" }
                require(allocation.optInt("damageDeflection", 0) in setOf(0,2,4,6,8,10)) { "Damage Deflection inválido" }
                require(allocation.optInt("fumbleRecovery", 0) in setOf(0,4)) { "Fumble Recovery inválido" }
                require(allocation.optInt("precisionAttack", 0) in setOf(0,3,6,9)) { "Precision Attack inválido" }
                val flowBefore = combatFlow(previous); val flowAfter = combatFlow(next)
                val active = flowBefore.optBoolean("active", false); val beforeInitiative = evidence.optBoolean("beforeInitiative", false)
                if (active && !beforeInitiative) {
                    require(!flowBefore.optBoolean("playerActionUsed", false)) { "Ação do turno já consumida" }
                    require(evidence.optBoolean("consumesAction", false) && flowAfter.optBoolean("playerActionUsed", false)) { "Realocação em combate consome Ação" }
                }
            }
            "lawman_backup_call" -> {
                require(role == "lawman") { "Backup exige Lawman" }
                val roll = evidence.optInt("callRoll", 0); require(roll in 1..10) { "d10 de Backup inválido" }
                val success = roll <= rank; require(evidence.optBoolean("success", false) == success) { "Resultado de Backup divergente" }
                val stateBefore = previous.optJSONObject("roleAbilityState")?.optJSONObject("backup") ?: JSONObject()
                val stateAfter = next.optJSONObject("roleAbilityState")?.optJSONObject("backup") ?: error("Estado Backup ausente")
                val attemptsBefore = stateBefore.optJSONArray("attempts")?.length() ?: 0
                val attemptsAfter = stateAfter.optJSONArray("attempts")?.length() ?: 0
                require(attemptsAfter == attemptsBefore + 1) { "Histórico de Backup divergente" }
                val pendingBefore = stateBefore.optJSONArray("pending")?.length() ?: 0
                val pendingAfter = stateAfter.optJSONArray("pending")?.length() ?: 0
                if (success) {
                    val arrival = evidence.optInt("arrivalRoll", 0); require(arrival in 1..6) { "d6 de chegada inválido" }
                    val currentRound = evidence.optInt("currentRound", 1).coerceAtLeast(1)
                    require(evidence.optInt("arrivalRound", -1) == currentRound + arrival) { "Round de chegada divergente" }
                    var tier = backupTier(rank); if (arrival == 6) tier = (tier + 1).coerceAtMost(6)
                    require(evidence.optInt("tier", -1) == tier) { "Tier de Backup divergente" }
                    require(evidence.optInt("groups", -1) == if (rank == 10) 2 else 1) { "Grupos de Backup divergentes" }
                    require(pendingAfter == pendingBefore + 1) { "Resposta de Backup não persistida" }
                } else require(pendingAfter == pendingBefore) { "Falha de Backup não pode criar resposta" }
                val flowBefore = combatFlow(previous); if (flowBefore.optBoolean("active", false)) {
                    require(!flowBefore.optBoolean("playerActionUsed", false)) { "Ação do turno já consumida" }
                    require(evidence.optBoolean("consumesAction", false) && combatFlow(next).optBoolean("playerActionUsed", false)) { "Chamar Backup consome Ação" }
                }
            }
            "lawman_backup_arrive" -> {
                require(role == "lawman") { "Chegada de Backup exige Lawman" }
                val round = evidence.optInt("currentRound", 0); require(round >= 1) { "Round de chegada inválido" }
                val sceneId = evidence.optString("sceneId"); require(sceneId.isNotBlank()) { "Cena de chegada ausente" }
                val arrived = evidence.optJSONArray("arrivedRequests") ?: JSONArray(); require(arrived.length() >= 1) { "Nenhuma resposta de Backup chegou" }
                val tokens = evidence.optJSONArray("tokenIds") ?: JSONArray(); val allyCount = evidence.optInt("allyCount", 0); require(allyCount == tokens.length() && allyCount >= 1) { "Contagem de aliados divergente" }
                val beforeBackup = previous.optJSONObject("roleAbilityState")?.optJSONObject("backup") ?: JSONObject()
                val afterBackup = next.optJSONObject("roleAbilityState")?.optJSONObject("backup") ?: error("Estado Backup ausente")
                val beforePending = beforeBackup.optJSONArray("pending") ?: JSONArray(); val afterPending = afterBackup.optJSONArray("pending") ?: JSONArray(); val beforeAllies = beforeBackup.optJSONArray("allies") ?: JSONArray(); val afterAllies = afterBackup.optJSONArray("allies") ?: JSONArray()
                require(afterAllies.length() == beforeAllies.length() + allyCount) { "Aliados de Backup divergentes" }
                val arrivedIds = (0 until arrived.length()).map { arrived.optString(it) }.toSet(); require(arrivedIds.size == arrived.length()) { "Resposta de Backup duplicada" }
                var expectedAllies = 0
                for (i in 0 until beforePending.length()) {
                    val req = beforePending.optJSONObject(i) ?: continue
                    if (req.optString("id") in arrivedIds) {
                        require(req.optString("status", "en_route") == "en_route") { "Resposta já processada" }
                        require(req.optInt("arrivalRound", Int.MAX_VALUE) <= round) { "Backup chegou cedo demais" }
                        val tier=req.optInt("tier",0); require(tier in 1..6) { "Tier de chegada inválido" }
                        val groups=req.optInt("groups",1).coerceAtLeast(1)
                        val perGroup=when(tier){1,2->4;3,5,6->2;4->1;else->0}
                        expectedAllies += perGroup*groups
                    }
                }
                require(expectedAllies == allyCount) { "Quantidade de Backup não corresponde ao tier" }
                require(afterPending.length() == beforePending.length() - arrivedIds.size) { "Fila de Backup divergente" }
                val tokenSet = mutableSetOf<String>()
                for (i in beforeAllies.length() until afterAllies.length()) {
                    val ally = afterAllies.optJSONObject(i) ?: error("Aliado inválido")
                    val tokenId=ally.optString("tokenId")
                    require(tokenId.isNotBlank() && tokenSet.add(tokenId)) { "Token aliado duplicado" }
                    require(ally.optString("disposition") == "friendly" && ally.optBoolean("gmControlled", false)) { "Backup deve ser friendly e controlado pelo Mestre" }
                    require(ally.optString("sceneId") == sceneId) { "Cena do aliado divergente" }
                    require(ally.optInt("hp",0) > 0 && ally.optInt("sp",-1) >= 0) { "Stat block de Backup inválido" }
                }
            }
            else -> error("Ação de Role Ability não suportada")
        }
    }

    private val interfaceRedPharmaceuticalIds = setOf("antibiotic", "rapidetox", "speedheal", "stim", "surge", "sedative", "veritas")
    private val hornetCompoundItems = mapOf("delaying" to "hornet_delaying_compound", "distilling" to "hornet_distilling_compound", "osmosis" to "hornet_osmosis_compound")

    private fun interfaceRedEnabled(character: JSONObject): Boolean =
        character.optJSONObject("campaignState")?.optJSONObject("contentModules")?.optBoolean("interface_red", false) ?: false

    private fun medicalTechPharmaceuticalProfile(character: JSONObject): Pair<Int, Int> {
        val medicine = character.optJSONObject("roleAbilityState")?.optJSONObject("medicine") ?: JSONObject()
        val pharma = medicine.optInt("pharmaceuticals", 0).coerceIn(0, 5)
        val cryo = medicine.optInt("cryosystem", 0).coerceIn(0, 5)
        return pharma to (pharma + cryo).coerceAtMost(10)
    }

    private fun knownPharmaceuticals(character: JSONObject): Set<String> {
        val a = character.optJSONObject("roleAbilityState")?.optJSONArray("pharmaceuticalAccess") ?: JSONArray()
        return (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }.toSet()
    }

    private fun elapsedMinutes(character: JSONObject): Long {
        val clock = character.optJSONObject("campaignState")?.optJSONObject("worldClock") ?: JSONObject()
        return if (clock.has("elapsedMinutes")) clock.optLong("elapsedMinutes", 0L) else clock.optLong("elapsedSeconds", 0L) / 60L
    }

    private fun inventoryHasCompound(character: JSONObject, toxinId: String, compoundId: String): Boolean {
        val inventory = character.optJSONArray("inventory") ?: JSONArray()
        for (i in 0 until inventory.length()) {
            val row = inventory.optJSONObject(i) ?: continue
            if (row.optString("itemId") != toxinId) continue
            val compounds = row.optJSONArray("hornetCompounds") ?: continue
            for (j in 0 until compounds.length()) if (compounds.optJSONObject(j)?.optString("id") == compoundId) return true
        }
        return false
    }

    private fun hasInterfaceRedPharmaEffect(character: JSONObject, kind: String): Boolean {
        val effects = character.optJSONObject("campaignState")?.optJSONObject("interfaceRed")?.optJSONObject("pharmaceuticals")?.optJSONArray("effects") ?: return false
        return (0 until effects.length()).any { effects.optJSONObject(it)?.optString("kind") == kind }
    }

    private fun validateInterfaceRedTransition(previous: JSONObject, next: JSONObject, action: String, evidence: JSONObject) {
        require(interfaceRedEnabled(previous) && interfaceRedEnabled(next)) { "Módulo Interface RED não está habilitado" }
        val (pharmaPoints, medicalTechSkill) = medicalTechPharmaceuticalProfile(previous)
        val formulaId = evidence.optString("formulaId")
        when (action) {
            "pharmaceutical_formula_configure" -> {
                require(previous.optString("role").lowercase() == "medtech") { "Pharmaceuticals exigem Medtech" }
                require(formulaId in interfaceRedPharmaceuticalIds) { "Fórmula farmacêutica desconhecida" }
                require(pharmaPoints > 0) { "Sem pontos em Pharmaceuticals" }
                val afterKnown = knownPharmaceuticals(next)
                require(formulaId in afterKnown && afterKnown.size <= pharmaPoints) { "Acesso farmacêutico divergente" }
                require(evidence.optInt("slot", -1) in 0 until pharmaPoints) { "Vaga farmacêutica inválida" }
                require(evidence.optInt("pharmaceuticalPoints", -1) == pharmaPoints) { "Pontos de Pharmaceuticals divergentes" }
            }
            "pharmaceutical_synthesize" -> {
                require(previous.optString("role").lowercase() == "medtech") { "Pharmaceuticals exigem Medtech" }
                require(formulaId in interfaceRedPharmaceuticalIds && formulaId in knownPharmaceuticals(previous)) { "Fórmula não conhecida" }
                require(medicalTechSkill > 0 && evidence.optInt("medicalTechSkill", -1) == medicalTechSkill) { "Medical Tech divergente" }
                require(evidence.optInt("materialsCost", -1) == 200 && evidence.optInt("durationMinutes", -1) == 60 && evidence.optInt("dv", -1) == 13) { "Parâmetros de síntese divergentes" }
                val beforeCash = previous.optJSONObject("economy")?.optInt("eurobucks", 0) ?: 0
                val afterCash = next.optJSONObject("economy")?.optInt("eurobucks", 0) ?: 0
                require(beforeCash >= 200 && afterCash == beforeCash - 200) { "Materiais da síntese não foram debitados corretamente" }
                val beforeMinute = elapsedMinutes(previous); val afterMinute = elapsedMinutes(next)
                require(afterMinute == beforeMinute + 60L && evidence.optLong("clockBeforeMinute", -1L) == beforeMinute && evidence.optLong("clockAfterMinute", -1L) == afterMinute) { "Relógio da síntese divergente" }
                val roll = evidence.optJSONObject("roll") ?: error("Rolagem de síntese ausente")
                val expectedTotal = (previous.optJSONObject("stats")?.optInt("TECH", 0) ?: 0) + medicalTechSkill + roll.optInt("total", Int.MIN_VALUE)
                require(evidence.optInt("total", Int.MIN_VALUE) == expectedTotal) { "Total de síntese divergente" }
                val success = expectedTotal > 13
                require(evidence.optBoolean("success", !success) == success) { "Resultado de síntese divergente" }
                val doses = if (success) medicalTechSkill else 0
                require(evidence.optInt("doses", -1) == doses) { "Doses sintetizadas divergentes" }
                require(inventoryQuantity(next, formulaId) == inventoryQuantity(previous, formulaId) + doses) { "Inventário farmacêutico divergente" }
            }
            "hornet_compound_mix" -> {
                val compoundId = evidence.getString("compoundId")
                val compoundItem = hornetCompoundItems[compoundId] ?: error("Composto Hornet desconhecido")
                val toxinId = evidence.getString("toxinId")
                require(toxinId in setOf("poisonVial", "biotoxinVial")) { "Alvo da mistura deve ser Poison/Biotoxin" }
                require(inventoryQuantity(previous, compoundItem) >= 1 && inventoryQuantity(next, compoundItem) == inventoryQuantity(previous, compoundItem) - 1) { "Composto não consumido corretamente" }
                require(inventoryQuantity(next, toxinId) == inventoryQuantity(previous, toxinId)) { "Mistura não deve consumir o frasco de toxina" }
                require(inventoryHasCompound(next, toxinId, compoundId)) { "Perfil do composto não foi persistido na toxina" }
                if (compoundId == "delaying") require(evidence.optInt("delayMinutes", 0) in setOf(1, 60)) { "Atraso inválido" }
                if (compoundId == "distilling") require(evidence.optInt("dv", -1) in setOf(15, 17)) { "DV destilado inválido" }
                if (compoundId == "osmosis") require(evidence.optBoolean("contact", false)) { "Osmosis deve gerar toxina de contato" }
                if (combatFlow(previous).optBoolean("active", false)) {
                    require(!combatFlow(previous).optBoolean("playerActionUsed", false) && combatFlow(next).optBoolean("playerActionUsed", false)) { "Mistura deve consumir Ação" }
                }
            }
            "hornet_pharmaceutical_administer" -> {
                require(previous.optString("role").lowercase() == "medtech") { "Pharmaceuticals exigem Medtech" }
                require(formulaId in setOf("sedative", "veritas")) { "Pharmaceutical Hornet desconhecido" }
                require(evidence.optString("target") == "self") { "Administração direta só valida alvo próprio" }
                require(inventoryQuantity(previous, formulaId) >= 1 && inventoryQuantity(next, formulaId) == inventoryQuantity(previous, formulaId) - 1) { "Dose não consumida corretamente" }
                if (evidence.optBoolean("effectApplied", false)) require(hasInterfaceRedPharmaEffect(next, formulaId)) { "Efeito farmacêutico ativo ausente" }
                if (combatFlow(previous).optBoolean("active", false)) require(!combatFlow(previous).optBoolean("playerActionUsed", false) && combatFlow(next).optBoolean("playerActionUsed", false)) { "Administração deve consumir Ação" }
            }
            "hornet_pharmaceutical_inject" -> {
                require(previous.optString("role").lowercase() == "medtech") { "Pharmaceuticals exigem Medtech" }
                require(formulaId in setOf("sedative", "veritas")) { "Pharmaceutical Hornet desconhecido" }
                require(combatFlow(previous).optBoolean("active", false)) { "Airhypo tático exige combate" }
                require(!combatFlow(previous).optBoolean("playerActionUsed", false) && combatFlow(next).optBoolean("playerActionUsed", false)) { "Ataque com Airhypo deve consumir Ação" }
                require(inventoryQuantity(previous, "airhypo") >= 1 && evidence.optBoolean("airhypo", false)) { "Airhypo ausente" }
                val hit = evidence.optInt("attack", Int.MIN_VALUE) > evidence.optInt("defense", Int.MAX_VALUE)
                require(evidence.optBoolean("hit", !hit) == hit) { "Resultado do Airhypo divergente" }
                require(inventoryQuantity(next, formulaId) == inventoryQuantity(previous, formulaId) - if (hit) 1 else 0) { "Consumo da dose no Airhypo divergente" }
                require(evidence.optInt("quantitySpent", -1) == if (hit) 1 else 0) { "Quantidade declarada do Airhypo divergente" }
                val targetKey = evidence.optString("targetKey")
                require(targetKey.isNotBlank()) { "Alvo do Airhypo ausente" }
                if (hit && evidence.optBoolean("effectApplied", false)) {
                    val target = npcCombatant(next, targetKey)
                    require(target.length() > 0) { "Estado do alvo não persistido" }
                    if (formulaId == "sedative") require(target.optBoolean("unconscious", false)) { "Sedative aplicado sem inconsciência" }
                    if (formulaId == "veritas") {
                        val effects = target.optJSONArray("interfaceRedPharmaceuticals") ?: JSONArray()
                        require((0 until effects.length()).any { effects.optJSONObject(it)?.optString("kind") == "veritas" }) { "Veritas aplicado sem estado persistido" }
                    }
                }
            }
            else -> error("Ação Interface RED não suportada")
        }
    }

    private fun validateSupplementTransition(previous: JSONObject, next: JSONObject, mechanic: String, action: String, evidence: JSONObject) {
        val campaign = next.optJSONObject("campaignState") ?: error("campaignState ausente")
        when (mechanic) {
            "world" -> {
                require(action in setOf("night_city_weather", "no_place_like_home_designate")) { "Ação world não suportada" }
                val systems = campaign.optJSONObject("worldSystems") ?: error("worldSystems ausente")
                if (action == "night_city_weather") require(systems.optJSONObject("weather") != null) { "Clima não persistido" }
                if (action == "no_place_like_home_designate") require(systems.optJSONObject("headquarters") != null) { "Headquarters não persistido" }
            }
            "downtime" -> {
                require(action in setOf("salvage_start", "salvage_resolve", "salvage_select_good", "salvage_complete", "no_place_like_home_group_ip", "no_place_like_home_practice", "no_place_like_home_monthly_morale", "no_place_like_home_improvement", "no_place_like_home_upgrade")) { "Ação downtime não suportada" }
                val systems = campaign.optJSONObject("worldSystems") ?: error("worldSystems ausente")
                if (action.startsWith("salvage_")) require(systems.optJSONObject("salvage") != null) { "Salvaging não persistido" }
                if (action.startsWith("no_place_like_home_")) require(systems.optJSONObject("headquarters") != null) { "Headquarters não persistido" }
            }
            "mission" -> {
                require(action in setOf("going_quiet_new_mission", "going_quiet_new_beat", "going_quiet_flash_of_luck", "going_quiet_flash_refund", "going_quiet_quiet_jack_in", "going_quiet_stealth_ice", "going_quiet_stealth_watcher", "going_quiet_stealth_interaction", "going_quiet_stealth_jack_out")) { "Ação mission não suportada" }
                require(campaign.optJSONObject("goingQuiet") != null) { "Going Quiet não persistido" }
                if (action.startsWith("going_quiet_stealth_") || action == "going_quiet_quiet_jack_in") {
                    val stealth = campaign.optJSONObject("goingQuiet")?.optJSONObject("stealthNetrun") ?: error("Stealth Netrunning não persistido")
                    require(evidence.optString("source").contains("going-quiet", ignoreCase = true)) { "Fonte Going Quiet ausente" }
                    if (action == "going_quiet_quiet_jack_in") {
                        require(evidence.optInt("totalNetActionsSpent", 0) == 2) { "Quiet Jack In deve gastar Jack In + 1 NET Action adicional" }
                        require(evidence.has("success")) { "Resultado Quiet Jack In ausente" }
                    }
                    if (action == "going_quiet_stealth_ice") {
                        require(evidence.optBoolean("speedCheckReplaced", false)) { "Stealth vs Black ICE deve substituir Speed Check" }
                        require(evidence.optString("iceId").isNotBlank()) { "Black ICE ausente" }
                    }
                    if (action == "going_quiet_stealth_watcher") require(evidence.optString("watcherId").isNotBlank()) { "Watcher ausente" }
                    if (action == "going_quiet_stealth_interaction" && evidence.optBoolean("breaksStealth", false)) require(!stealth.optBoolean("stealthed", true)) { "Interação proibida não quebrou stealth" }
                    if (action == "going_quiet_stealth_jack_out") require(!stealth.optBoolean("stealthed", true)) { "Jack Out não encerrou stealth" }
                }
                if (action == "going_quiet_flash_of_luck" && evidence.optBoolean("consumesAction", false) && combatFlow(previous).optBoolean("active", false)) {
                    require(!combatFlow(previous).optBoolean("playerActionUsed", false)) { "Ação do turno já consumida" }
                    require(combatFlow(next).optBoolean("playerActionUsed", false)) { "Flash of Luck não consumiu Ação padrão" }
                }
            }
            "single_player_mode" -> {
                require(action in setOf("single_player_oracle", "single_player_open_prompt", "single_player_mission_start", "single_player_beat", "single_player_plot_twist", "single_player_morale", "single_player_clock_create", "single_player_clock_trigger", "single_player_clock_devils_luck", "single_player_clock_reclaim")) { "Ação Single Player Mode não suportada" }
                val solo = campaign.optJSONObject("singlePlayerMode") ?: error("Single Player Mode não persistido")
                require(evidence.optString("source").contains("Single Player Mode")) { "Fonte Single Player ausente" }
                if (action == "single_player_oracle") {
                    require(evidence.optString("probability") in setOf("certain", "likely", "fifty_fifty", "unlikely", "impossible")) { "Probabilidade Oracle inválida" }
                    require(evidence.optInt("roll", 0) in 1..100) { "d100 Oracle inválido" }
                    require(evidence.optString("outcome") in setOf("no", "no_complication", "complicated", "yes_complication", "yes")) { "Resultado Oracle inválido" }
                }
                if (action == "single_player_morale") {
                    require(evidence.optString("mentality") in setOf("lost", "experienced", "trained", "inexperienced", "streetrat")) { "Mentalidade Morale inválida" }
                    require(evidence.optInt("roll", 0) in 1..10) { "d10 Morale inválido" }
                }
                if (action.startsWith("single_player_clock_")) {
                    require(evidence.optString("clockId").isNotBlank()) { "Clock ID ausente" }
                    require(solo.optJSONArray("clocks") != null) { "Solo Play Clocks não persistidos" }
                }
            }
            "interface_red_vol5" -> {
                require(action in setOf("vol5_mystery_create", "vol5_evidence_check", "vol5_focus_rest", "vol5_deduction_hint", "vol5_cyberpet_purchase", "vol5_cyberpet_command", "vol5_cyberpet_train", "vol5_screamsheet_generate")) { "Ação Interface RED Vol.5 não suportada" }
                val vol5 = campaign.optJSONObject("interfaceRedVol5") ?: throw IllegalArgumentException("Estado Interface RED Vol.5 não persistido")
                if (action.startsWith("vol5_mystery_") || action in setOf("vol5_evidence_check", "vol5_focus_rest", "vol5_deduction_hint")) require(vol5.optJSONArray("mysteries") != null) { "Mysteries não persistidos" }
                if (action.startsWith("vol5_cyberpet_")) require(vol5.optJSONArray("cyberpets") != null) { "Cyberpets não persistidos" }
                if (action == "vol5_screamsheet_generate") require(vol5.optJSONArray("screamsheets") != null) { "Screamsheet não persistido" }
            }
            "hope_reborn" -> {
                require(action in setOf("hope_campaign_start", "hope_campaign_mission_start", "hope_campaign_beat", "hope_campaign_beat_jump", "hope_campaign_mission_complete", "hope_agent_hack", "hope_agent_command", "hope_agent_reboot", "hope_derby_start", "hope_derby_round", "hope_derby_score", "hope_derby_penalty", "hope_derby_action")) { "Ação Hope Reborn não suportada" }
                val hope = campaign.optJSONObject("hopeReborn") ?: error("Hope Reborn não persistido")
                require(evidence.optString("source").contains("Hope Reborn")) { "Fonte Hope Reborn ausente" }
                if (action.startsWith("hope_campaign_")) {
                    require(hope.optString("currentMissionId").isNotBlank()) { "Missão Hope Reborn ausente" }
                    require(hope.optInt("currentBeatIndex", -1) >= 0) { "Beat Hope Reborn inválido" }
                }
                if (action == "hope_agent_hack") {
                    require(evidence.optString("targetId").isNotBlank()) { "Agent alvo ausente" }
                    require(evidence.optString("access") in setOf("remote", "physical")) { "Modo de acesso inválido" }
                    require(evidence.optString("quality") in setOf("poor", "standard", "excellent")) { "Qualidade de Agent inválida" }
                    require(evidence.optInt("durationSeconds", 0) == 60) { "Hack de Agent deve consumir 60 segundos" }
                    require(hope.optJSONObject("agentHacks")?.optJSONObject(evidence.optString("targetId")) != null) { "Hack de Agent não persistido" }
                }
                if (action == "hope_agent_command") {
                    require(evidence.optString("targetId").isNotBlank()) { "Agent alvo ausente" }
                    require(evidence.optString("commandType") in setOf("basic", "core", "secure")) { "Tipo de comando inválido" }
                    require(evidence.optInt("durationSeconds", 0) in setOf(3, 60, 300)) { "Duração de comando inválida" }
                }
                if (action == "hope_agent_reboot") require(evidence.optInt("durationSeconds", 0) == 300) { "Reboot deve consumir 300 segundos" }
                if (action.startsWith("hope_derby_")) require(hope.optJSONObject("rollerDerby") != null) { "Roller Derby não persistido" }
            }
            "street_stories" -> {
                require(action in setOf("street_stories_mission_start", "street_stories_beat", "street_stories_complete", "street_stories_offscreen_sync", "street_stories_npc_spawn", "street_stories_net_floor")) { "Ação Street Stories não suportada" }
                val systems = campaign.optJSONObject("worldSystems") ?: error("worldSystems ausente")
                val stories = systems.optJSONObject("streetStories") ?: error("Street Stories não persistido")
                val storyCampaign = stories.optJSONObject("campaign") ?: error("Campanha Street Stories ausente")
                require(evidence.optString("source").contains("Street Stories")) { "Fonte Street Stories ausente" }
                when (action) {
                    "street_stories_mission_start", "street_stories_beat" -> {
                        require(storyCampaign.optString("missionId").isNotBlank()) { "Missão Street Stories ausente" }
                        require(storyCampaign.optInt("beatIndex", -1) >= 0) { "Beat Street Stories inválido" }
                    }
                    "street_stories_complete" -> {
                        val completedId = evidence.optString("missionId")
                        require(completedId.isNotBlank()) { "Missão concluída ausente" }
                        val completed = storyCampaign.optJSONArray("completed") ?: error("Lista de missões concluídas ausente")
                        require((0 until completed.length()).any { completed.optString(it) == completedId }) { "Conclusão Street Stories não persistida" }
                    }
                    "street_stories_npc_spawn" -> {
                        require(evidence.optString("profileId").isNotBlank()) { "profileId Street Stories obrigatório" }
                        require(evidence.optString("sceneId").isNotBlank()) { "sceneId Street Stories obrigatório" }
                        require(evidence.optString("tokenId").isNotBlank()) { "tokenId Street Stories obrigatório" }
                        require(evidence.optBoolean("sourceBound", false)) { "NPC Street Stories deve ser source-bound" }
                        require(evidence.optBoolean("canonicalProfile", false)) { "NPC Street Stories exige perfil canônico" }
                    }
                    "street_stories_net_floor" -> {
                        require(evidence.optBoolean("sourceBound", false)) { "NET Street Stories exige sourceBound=true" }
                        require(evidence.optBoolean("graphComplete", false)) { "NET Street Stories exige graphComplete=true" }
                        require(evidence.optString("architectureId").isNotBlank()) { "architectureId obrigatório" }
                        require(evidence.optString("floor").isNotBlank()) { "floor obrigatório" }
                        require(evidence.optInt("nodeIndex", -1) >= 0) { "nodeIndex inválido" }
                    }
                    "street_stories_offscreen_sync" -> {
                        val offscreen = stories.optJSONObject("offscreen") ?: error("Mundo Vivo Street Stories ausente")
                        require(evidence.optBoolean("projected", false)) { "Evento off-screen deve ser declarado projetado" }
                        require(!evidence.optBoolean("canonical", true)) { "Evento off-screen não pode ser declarado canônico" }
                        require(!evidence.optBoolean("mutatesMissionState", true)) { "Evento off-screen não pode alterar missão" }
                        require(offscreen.optLong("lastTickMinute", -1L) >= 0L) { "Relógio off-screen inválido" }
                        require(evidence.optBoolean("sourceBound", false)) { "Mundo Vivo Street Stories deve ser source-bound" }
                        require(evidence.optString("graphVersion") in setOf("R5.03", "R5.04", "R5.16", "R5.37", "R5.39")) { "Grafo Mundo Vivo Street Stories inválido" }
                        if (evidence.optString("graphVersion") in setOf("R5.04", "R5.16", "R5.37")) {
                            require(evidence.optString("lifecycleVersion") in setOf("R5.04", "R5.16", "R5.37")) { "Lifecycle Mundo Vivo Street Stories inválido" }
                            require(evidence.optInt("openLeadCount", -1) in 0..64) { "Fila de leads Street Stories inválida" }
                            require(evidence.optInt("criticalActorCount", -1) in 0..87) { "Contagem de atores críticos inválida" }
                            require(evidence.optInt("decayTicks", -1) >= 0) { "Decay ticks inválido" }
                        }
                        if (evidence.optString("graphVersion") == "R5.16") {
                            require(evidence.optInt("unifiedActorCount", -1) == 204) { "Mundo Vivo 2.0 deve unificar 204 atores source-bound" }
                            require(evidence.optInt("factionCount", -1) == 16) { "Mundo Vivo 2.0 deve preservar 16 facções source-bound" }
                            require(evidence.optInt("consequenceCount", -1) in 0..128) { "Consequências projetadas inválidas" }
                            require(evidence.optInt("rumorCount", -1) in 0..64) { "Rumores projetados inválidos" }
                        }
                        if (evidence.optString("graphVersion") in setOf("R5.37", "R5.39")) {
                            require(evidence.optInt("unifiedActorCount", -1) == 204) { "Mundo Vivo 3.0 deve preservar 204 atores source-bound" }
                            require(evidence.optInt("factionCount", -1) == 16) { "Mundo Vivo 3.0 deve preservar 16 facções source-bound" }
                            require(evidence.optInt("consequenceCount", -1) in 0..128) { "Consequências projetadas inválidas" }
                            require(evidence.optInt("rumorCount", -1) in 0..64) { "Rumores projetados inválidos" }
                            val alive = evidence.optInt("aliveActorCount", -1)
                            val dead = evidence.optInt("deadActorCount", -1)
                            val injured = evidence.optInt("injuredActorCount", -1)
                            require(alive in 0..204 && dead in 0..204 && alive + dead == 204) { "Lifecycle de atores do Mundo Vivo 3.0 inválido" }
                            require(injured in 0..alive) { "Contagem de feridos do Mundo Vivo 3.0 inválida" }
                            require(evidence.optInt("memoryCount", -1) >= 0) { "Memórias persistentes do Mundo Vivo 3.0 inválidas" }
                            require(evidence.optInt("commitmentCount", -1) >= 0) { "Compromissos persistentes do Mundo Vivo 3.0 inválidos" }
                            require(evidence.optInt("pendingMasterEventCount", -1) in 0..48) { "Fila do Mestre no Mundo Vivo 3.0 inválida" }
                            require(evidence.optInt("marketPressure", -1) in 0..100) { "Pressão econômica do Mundo Vivo 3.0 inválida" }
                            require(!evidence.optBoolean("priceMutationAllowed", true)) { "Mundo Vivo 3.0 não pode alterar preços canônicos automaticamente" }
                            require(evidence.optInt("simulationPulseCount", -1) in 0..96) { "Budget de simulação do Mundo Vivo 3.0 inválido" }
                        }
                        require(evidence.optInt("actorCount", 0) == 87) { "Mundo Vivo deve preservar 87 biografias" }
                        require(evidence.optInt("explicitLinkCount", -1) >= 0) { "Contagem de vínculos explícitos inválida" }
                        require(evidence.optInt("activeLocationCount", -1) in 0..41) { "Contagem de locais ativos inválida" }
                    }
                }
            }
            "mobility" -> {
                require(action in setOf("cyberchair_mount", "cyberchair_dismount")) { "Ação Cyberchair não suportada" }
                val mobility = campaign.optJSONObject("mobility") ?: error("Estado de mobilidade ausente")
                val cyber = mobility.optJSONObject("cyberchair") ?: error("Estado Cyberchair ausente")
                require(evidence.optString("source").contains("Cyberchairs", ignoreCase = true)) { "Fonte Cyberchairs ausente" }
                if (action == "cyberchair_mount") {
                    require(evidence.optString("model") in setOf("mercurius", "spider")) { "Modelo Cyberchair inválido" }
                    require(evidence.optString("control") in setOf("interface_plug", "armrest_hand")) { "Controle Cyberchair inválido" }
                    require(evidence.optBoolean("empImmune", false)) { "Cyberchair deve preservar imunidade a EMP" }
                    require(evidence.optInt("move", -1) in 0..5) { "MOVE Cyberchair inválido" }
                    val chair = cyber.optJSONObject("chair") ?: error("Cyberchair montado não persistido")
                    require(chair.optString("model") == evidence.optString("model")) { "Modelo Cyberchair persistido divergente" }
                    require(chair.optString("pilotId").isNotBlank()) { "Piloto Cyberchair ausente" }
                } else {
                    require(cyber.isNull("chair")) { "Cyberchair ainda ativo após desmontar" }
                }
            }
            "hardened_adversaries" -> {
                require(action == "hardened_spawn") { "Ação Hardened não suportada" }
                require(evidence.optString("profileId").isNotBlank()) { "Perfil Hardened ausente" }
                require(evidence.optString("kind") in setOf("mook", "lieutenant")) { "Tipo Hardened inválido" }
                require(evidence.optInt("count", 0) in 1..4) { "Quantidade Hardened inválida" }
                require(evidence.optString("sceneId").isNotBlank()) { "Cena Hardened ausente" }
                require(evidence.optString("tokenId").isNotBlank()) { "Token Hardened ausente" }
                require(evidence.optBoolean("sourceBound", false)) { "Hardened deve ser source-bound" }
                require(evidence.optBoolean("canonicalProfile", false)) { "Hardened exige perfil oficial" }
                require(evidence.optString("source").contains("Hardened", ignoreCase = true)) { "Fonte Hardened ausente" }
                require(campaign.optJSONObject("worldSystems")?.optJSONObject("hardenedAdversaries") != null) { "Estado Hardened não persistido" }
            }
            "old_guns" -> {
                require(action == "old_guns_convert") { "Ação Old Guns não suportada" }
                require(evidence.optBoolean("sourceBound", false) && !evidence.optBoolean("exotic", true)) { "Old Guns exige conversão source-bound não Exótica" }
                require(evidence.optBoolean("legacyAttachmentsStripped", false)) { "Attachments 2020 devem ser removidos" }
                require(evidence.optBoolean("gmMarketAssigned", false) && evidence.optInt("price", 0) > 0) { "Old Guns exige preço final atribuído pelo Mestre" }
                require(evidence.optInt("accuracy", -1) in 0..1) { "WA convertida inválida" }
                require(evidence.optString("quality") in setOf("poor", "standard", "excellent")) { "Qualidade Old Guns inválida" }
                require(evidence.optString("itemId").startsWith("old_gun_")) { "ID Old Guns inválido" }
                require(evidence.optString("source").contains("Old Guns", ignoreCase = true)) { "Fonte Old Guns ausente" }
                val old = campaign.optJSONObject("worldSystems")?.optJSONObject("oldGuns") ?: error("Estado Old Guns não persistido")
                val conversions = old.optJSONArray("conversions") ?: error("Conversões Old Guns ausentes")
                require((0 until conversions.length()).any { conversions.optJSONObject(it)?.optJSONObject("item")?.optString("id") == evidence.optString("itemId") }) { "Conversão Old Guns não encontrada" }
            }
            "npc" -> {
                require(action in setOf("danger_gal_spawn", "gang_guide_spawn", "everyday_people_spawn", "everyday_people_social_check", "atlas_population_spawn", "fast_and_furriest_spawn")) { "Ação NPC não suportada" }
                require(evidence.optString("profileId").isNotBlank()) { "NPC profileId ausente" }
                require(evidence.optString("source").isNotBlank()) { "Fonte NPC ausente" }
                if (action in setOf("danger_gal_spawn", "gang_guide_spawn", "everyday_people_spawn", "fast_and_furriest_spawn")) {
                    require(evidence.optString("tokenId").isNotBlank()) { "NPC tokenId ausente" }
                    require(evidence.optString("sceneId").isNotBlank()) { "NPC sceneId ausente" }
                }
                if (action == "fast_and_furriest_spawn") {
                    require(evidence.optString("profileId") in setOf("fast_furriest_fin_diesel", "fast_furriest_anne_bonny")) { "Perfil Fast & Furriest inválido" }
                    require(evidence.optBoolean("sourceBound", false) && evidence.optBoolean("canonicalProfile", false)) { "Fast & Furriest exige perfil oficial source-bound" }
                    require(evidence.optString("source").contains("Fast & Furriest", ignoreCase = true)) { "Fonte Fast & Furriest ausente" }
                    require(campaign.optJSONObject("worldSystems")?.optJSONObject("fastAndFurriest") != null) { "Estado Fast & Furriest não persistido" }
                }
                if (action == "gang_guide_spawn") {
                    require(evidence.optString("gangId").isNotBlank()) { "Gang Guide gangId ausente" }
                    require(evidence.optInt("count", 0) in 1..4) { "Quantidade Gang Guide inválida" }
                    require(campaign.optJSONObject("worldSystems")?.optJSONObject("gangGuide") != null) { "Gang Guide não persistido" }
                }
                if (action == "atlas_population_spawn") {
                    require(evidence.optString("poiCode").matches(Regex("[A-X]\\d+"))) { "Atlas poiCode inválido" }
                    require(evidence.optInt("count", 0) in 1..4) { "Quantidade Atlas inválida" }
                    require(evidence.optString("mode") in setOf("civilians", "mixed")) { "Modo Atlas inválido" }
                    require(evidence.optBoolean("nonCanonicalFrequency", false)) { "População Atlas deve declarar frequência não canônica" }
                    require(evidence.optString("ruleRef") == "braseiro://atlas-contextual-population-r4.97") { "Atlas ruleRef inválido" }
                    require(campaign.optJSONObject("worldSystems")?.optJSONObject("everydayPeople") != null) { "Everyday People não persistido" }
                    require(campaign.optJSONObject("worldSystems")?.optJSONObject("gangGuide") != null) { "Gang Guide não persistido" }
                }
                if (action == "everyday_people_social_check") {
                    require(evidence.optString("playerSkill").isNotBlank()) { "Perícia do Edgerunner ausente" }
                    require(evidence.optString("npcSkill").isNotBlank()) { "Perícia Everyday People ausente" }
                    val playerTotal = evidence.optInt("playerTotal", Int.MIN_VALUE)
                    val npcTotal = evidence.optInt("npcTotal", Int.MIN_VALUE)
                    require(playerTotal in -20..100 && npcTotal in -20..100) { "Totais do Opposed Check inválidos" }
                    require(campaign.optJSONObject("worldSystems")?.optJSONObject("everydayPeople") != null) { "Everyday People não persistido" }
                }
            }
            else -> error("Mecânica suplementar não suportada")
        }
    }

    private fun validateMechanicTransition(previous: JSONObject, next: JSONObject, mechanic: String, action: String, evidence: JSONObject) {
        if (mechanic == "netrunning") {
            validateNetrunTransition(previous, next, action, evidence)
            return
        }
        if (mechanic == "vehicle") {
            validateVehicleTransition(previous, next, action, evidence)
            return
        }
        if (mechanic == "economy") {
            validateEconomyTransition(previous, next, action, evidence)
            return
        }
        if (mechanic == "role_ability") {
            validateRoleAbilityTransition(previous, next, action, evidence)
            return
        }
        if (mechanic == "interface_red") {
            validateInterfaceRedTransition(previous, next, action, evidence)
            return
        }
        if (mechanic in setOf("world", "downtime", "mission", "single_player_mode", "interface_red_vol5", "hope_reborn", "street_stories", "npc", "mobility", "hardened_adversaries", "old_guns")) {
            validateSupplementTransition(previous, next, mechanic, action, evidence)
            return
        }
        if (mechanic == "cyberware") {
            if (action in setOf("cemk_cyberware_purchase_install", "cemk_cyberware_enhancement_install", "cemk_cyberware_enhancement_uninstall")) {
                require(evidence.optString("source").isNotBlank()) { "Fonte CEMK ausente" }
                if (action == "cemk_cyberware_purchase_install") {
                    val itemId = evidence.optString("itemId")
                    require(itemId in setOf("cemk_gorilla_arm", "cemk_mantis_blade", "cemk_monowire")) { "Cyberware CEMK inválido" }
                    require(evidence.optString("instanceId").isNotBlank()) { "Instância CEMK ausente" }
                    require(evidence.optBoolean("providerInstallationIncluded", false)) { "Instalação CEMK deve declarar provider incluso" }
                    val item = equipmentItem(itemId, previous) ?: error("Cyberware CEMK fora do catálogo")
                    val price = item.optInt("price", 0)
                    require(price > 0 && evidence.optInt("total", -1) == price) { "Preço CEMK divergente" }
                    val source = evidence.optString("currencySource")
                    val beforeEconomy = previous.optJSONObject("economy") ?: JSONObject()
                    val afterEconomy = next.optJSONObject("economy") ?: JSONObject()
                    val beforeBudget = beforeEconomy.optInt("equipmentBudget", 0); val afterBudget = afterEconomy.optInt("equipmentBudget", 0)
                    val beforeCash = beforeEconomy.optInt("eurobucks", 0); val afterCash = afterEconomy.optInt("eurobucks", 0)
                    if (source == "equipmentBudget") require(afterBudget == beforeBudget - price && afterCash == beforeCash) { "Débito CEMK de orçamento divergente" }
                    else { require(source == "eurobucks") { "Fonte de pagamento CEMK inválida" }; require(afterCash == beforeCash - price && afterBudget == beforeBudget) { "Débito CEMK de eurobucks divergente" } }
                    val afterCyber = next.optJSONArray("cyberware") ?: JSONArray(); require((0 until afterCyber.length()).any { afterCyber.optJSONObject(it)?.optString("instanceId") == evidence.optString("instanceId") && afterCyber.optJSONObject(it)?.optString("id") == itemId }) { "Cyberware CEMK não instalado" }
                } else {
                    val enhancementId = evidence.optString("enhancementId")
                    val targetInstanceId = evidence.optString("targetInstanceId")
                    require(enhancementId.isNotBlank()) { "Enhancement CEMK ausente" }
                    require(targetInstanceId.isNotBlank()) { "Alvo CEMK ausente" }
                    require(evidence.optBoolean("techService", false)) { "Enhancement CEMK exige Tech" }
                    require(!evidence.optBoolean("skillCheck", true)) { "Enhancement CEMK não usa Skill Check" }
                    require(evidence.optInt("elapsedMinutes", 0) == 60) { "Enhancement CEMK exige 1 hora" }
                    val beforeMinute = previous.optJSONObject("campaignState")?.optJSONObject("worldClock")?.optLong("elapsedMinutes", 0L) ?: 0L
                    val afterMinute = next.optJSONObject("campaignState")?.optJSONObject("worldClock")?.optLong("elapsedMinutes", 0L) ?: 0L
                    require(afterMinute == beforeMinute + 60L) { "Relógio CEMK deve avançar 1 hora" }
                    fun enhancementOf(ch: JSONObject): String? { val rows=ch.optJSONArray("cyberware")?:return null; for(i in 0 until rows.length()){ val row=rows.optJSONObject(i)?:continue; if(row.optString("instanceId")==targetInstanceId)return row.optJSONObject("enhancement")?.optString("id")?.takeIf{it.isNotBlank()} }; return null }
                    if (action == "cemk_cyberware_enhancement_install") { require(enhancementOf(previous) == null && enhancementOf(next) == enhancementId) { "Enhancement CEMK não instalado no alvo" }; require(inventoryQuantity(next, enhancementId) == inventoryQuantity(previous, enhancementId) - 1) { "Enhancement CEMK não consumido do inventário" } }
                    else { require(enhancementOf(previous) == enhancementId && enhancementOf(next) == null) { "Enhancement CEMK não removido do alvo" }; require(inventoryQuantity(next, enhancementId) == inventoryQuantity(previous, enhancementId) + 1) { "Enhancement CEMK removido não retornou ao inventário" } }
                }
                return
            }
            require(action == "activate_sandevistan") { "Ação de cyberware não suportada" }
            val installed = previous.optJSONArray("cyberware") ?: JSONArray()
            var hasSandevistan = false
            for (i in 0 until installed.length()) { val row = installed.optJSONObject(i) ?: continue; val k = (row.optString("id") + " " + row.optString("name")).lowercase(); if (row.optBoolean("installed", true) && k.contains("sandevistan")) { hasSandevistan = true; break } }
            require(hasSandevistan) { "Sandevistan não instalado" }
            val beforeFlow = combatFlow(previous); if (beforeFlow.optBoolean("active", false)) { require(!beforeFlow.optBoolean("playerActionUsed", false)) { "Ação do turno já consumida" }; require(combatFlow(next).optBoolean("playerActionUsed", false)) { "Sandevistan deve consumir Ação" } }
            val beforeCampaign = previous.optJSONObject("campaignState") ?: JSONObject(); val now = beforeCampaign.optJSONObject("worldClock")?.optLong("elapsedMinutes", 0L) ?: 0L
            val beforeSand = beforeCampaign.optJSONObject("cyberwareState")?.optJSONObject("sandevistan") ?: JSONObject(); require(now >= beforeSand.optLong("cooldownUntilMinute", 0L)) { "Sandevistan em cooldown" }
            val afterSand = next.optJSONObject("campaignState")?.optJSONObject("cyberwareState")?.optJSONObject("sandevistan") ?: error("Estado Sandevistan ausente")
            require(evidence.optLong("startsAtMinute", -1L) == now) { "Início Sandevistan divergente" }; require(afterSand.optLong("activeUntilMinute", -1L) == now + 1L && evidence.optLong("activeUntilMinute", -1L) == now + 1L) { "Duração Sandevistan divergente" }; require(afterSand.optLong("cooldownUntilMinute", -1L) == now + 61L && evidence.optLong("cooldownUntilMinute", -1L) == now + 61L) { "Cooldown Sandevistan divergente" }
            return
        }
        if (mechanic == "therapy") {
            require(action in setOf("therapy_start", "therapy_resolve")) { "Ação de terapia não suportada" }
            val beforeTherapy = previous.optJSONObject("campaignState")?.optJSONObject("therapy")
            val therapy = next.optJSONObject("campaignState")?.optJSONObject("therapy") ?: error("Estado de terapia ausente")
            val beforeClock = previous.optJSONObject("campaignState")?.optJSONObject("worldClock")?.optLong("elapsedMinutes", 0L) ?: 0L
            val afterClock = next.optJSONObject("campaignState")?.optJSONObject("worldClock")?.optLong("elapsedMinutes", 0L) ?: 0L
            val officialCosts = mapOf("humanity_standard" to 500, "humanity_extreme" to 1000, "addiction" to 1000)
            if (action == "therapy_start") {
                val existingPlan = beforeTherapy?.optJSONObject("activePlan")
                require(existingPlan == null) { "Já existe uma terapia ativa em andamento" }
                val plan = therapy.optJSONObject("activePlan") ?: error("Plano de terapia ausente")
                val therapyId = plan.optString("therapyId")
                val officialCost = officialCosts[therapyId] ?: error("Tipo de terapia inválido")
                val clinicianId = evidence.optString("clinicianId", plan.optString("clinicianId"))
                val patientId = evidence.optString("patientId", plan.optString("patientId"))
                val clinicianRole = evidence.optString("clinicianRole", "medtech").lowercase()
                require(clinicianRole == "medtech") { "Terapia exige um profissional Medtech" }
                require(clinicianId.isNotBlank() && patientId == previous.optString("characterId") && clinicianId != patientId && plan.optString("clinicianId")==clinicianId && plan.optString("patientId")==patientId) { "Paciente ou profissional inválido" }
                require(plan.optInt("clinicianTech",-1) in 1..10 && plan.optInt("clinicianMedicalTech",-1) in 0..10) { "Atributos Medtech ausentes ou inválidos" }
                storedCharacter(clinicianId)?.let { raw ->
                    val clinician = JSONObject(raw)
                    require(CpredRoleAdvancement.rankOf(clinician,"medtech") in 1..10) { "Ficha do profissional não possui função Medtech" }
                    val medicine = CpredRoleAdvancement.stateOf(clinician,"medtech")?.optJSONObject("medicine") ?: error("Medicine ausente")
                    val skill = medicine.optInt("pharmaceuticals",0)+medicine.optInt("cryosystem",0)
                    require(plan.optInt("clinicianTech") == clinician.optJSONObject("stats")?.optInt("TECH",-1) && plan.optInt("clinicianMedicalTech")==skill) { "Atributos divergem da ficha Medtech" }
                }
                val startedAt = plan.optLong("startedAtMinute", -1L)
                val completesAt = plan.optLong("completesAtMinute", -1L)
                require(startedAt == beforeClock && completesAt == startedAt + 10080L) { "Duração oficial de terapia deve ser 7 dias (10080 min)" }
                val cost = evidence.optInt("cost", plan.optInt("cost", -1))
                require(cost == officialCost && plan.optInt("cost", -1) == officialCost) { "Custo oficial de terapia divergente" }
                val beforeCash = previous.optJSONObject("economy")?.optInt("eurobucks", 0) ?: 0
                val afterCash = next.optJSONObject("economy")?.optInt("eurobucks", 0) ?: 0
                require(beforeCash >= officialCost && afterCash == beforeCash - officialCost) { "Saldo ou débito de terapia inválido" }
            } else {
                val prevPlan = beforeTherapy?.optJSONObject("activePlan") ?: error("Nenhuma terapia ativa para resolver")
                require(therapy.opt("activePlan") == null || therapy.opt("activePlan") == JSONObject.NULL) { "Plano de terapia ainda ativo após resolução" }
                val completesAt = prevPlan.optLong("completesAtMinute", Long.MAX_VALUE)
                require(afterClock == maxOf(beforeClock, completesAt)) { "Relógio de terapia deve avançar apenas o intervalo necessário" }
                val therapyId = prevPlan.optString("therapyId")
                val officialDv = if (therapyId == "humanity_extreme") 17 else 15
                require(prevPlan.optInt("dv", officialDv) == officialDv) { "DV oficial de terapia divergente" }
                val beforeHum = previous.optJSONObject("derived")?.optInt("humanity", 0) ?: 0
                val afterHum = next.optJSONObject("derived")?.optInt("humanity", 0) ?: 0
                val maxHum = CpredAdventureHumanity.maxHumanity(next)
                require(afterHum in beforeHum..maxHum) { "Humanidade após terapia fora dos limites oficiais (0..$maxHum)" }
                if (therapyId == "addiction") require(afterHum == beforeHum) { "Terapia de dependência não restaura Humanidade" }
                val first = evidence.getInt("d10First")
                val extra = evidence.getInt("d10Extra")
                require(first in 1..10 && (if (first == 1 || first == 10) extra in 1..10 else extra == 0)) { "D10 de terapia inválido" }
                val total = when(first) { 1 -> first-extra; 10 -> first+extra; else -> first }
                require(evidence.getInt("d10Total") == total) { "Total D10 de terapia divergente" }
                val tech = prevPlan.getInt("clinicianTech"); val medicalTech = prevPlan.getInt("clinicianMedicalTech")
                require(tech in 1..10 && medicalTech in 0..10) { "Atributos do Medtech inválidos" }
                require(evidence.getBoolean("success") == (tech+medicalTech+total > officialDv)) { "Sucesso da terapia divergente do DV" }
                require(evidence.has("d6Rolls")) { "Evidência de dados de terapia ausente" }
                if (evidence.has("d6Rolls")) {
                    val rolls = evidence.optJSONArray("d6Rolls") ?: JSONArray()
                    val expectedDice = when (therapyId) { "humanity_standard" -> 2; "humanity_extreme" -> 4; else -> 0 }
                    if (evidence.optBoolean("success", false)) {
                        require(rolls.length() == expectedDice) { "Quantidade de d6 da terapia divergente" }
                        val sumD6 = (0 until rolls.length()).sumOf { rolls.optInt(it, 0) }
                        require((0 until rolls.length()).all { rolls.optInt(it, 0) in 1..6 }) { "Valor de d6 inválido na terapia" }
                        require(afterHum == minOf(maxHum, beforeHum + sumD6)) { "Recuperação de Humanidade divergente da rolagem" }
                    } else {
                        require(afterHum == beforeHum) { "Terapia fracassada não pode recuperar Humanidade" }
                    }
                }
            }
            return
        }
        if (mechanic == "ally_control") {
            require(action in setOf("ally_mode_set", "ally_proposal_enqueue", "ally_proposal_approve", "ally_proposal_reject", "ally_action_authorize")) { "Ação de controle de aliados não suportada" }
            val allyCtrl = next.optJSONObject("campaignState")?.optJSONObject("allyControl") ?: error("Estado allyControl ausente")
            val byMember = allyCtrl.optJSONObject("byMember") ?: error("Mapa byMember ausente")
            val proposals = allyCtrl.optJSONArray("proposals") ?: JSONArray()
            val memberId = evidence.optString("memberId")
            require(memberId.isNotBlank()) { "memberId obrigatório" }
            val validModes = setOf("EU", "MESTRE", "MESTRE COM CURADORIA")
            val oldCtrl = allyState(previous)
            val oldMembers = oldCtrl.getJSONObject("byMember")
            val oldProposals = oldCtrl.getJSONArray("proposals")
            val oldUsed = oldCtrl.getJSONArray("usedAuthorizations")
            if (action != "ally_action_authorize") require((allyCtrl.optJSONArray("usedAuthorizations") ?: JSONArray()).toString()==oldUsed.toString()) { "Histórico de autorizações é imutável" }
            for (key in oldMembers.keys()) if (key != memberId || action !in setOf("ally_mode_set","ally_proposal_enqueue"))
                require(oldMembers.optJSONObject(key)?.toString()==byMember.optJSONObject(key)?.toString()) { "Outro aliado não pode ser alterado" }
            for (key in byMember.keys()) if (key != memberId) require(oldMembers.has(key)) { "Inclusão independente de aliado proibida" }
            if (action in setOf("ally_mode_set","ally_action_authorize")) require(proposals.toString()==oldProposals.toString()) { "Fila de propostas não pode ser alterada nesta ação" }
            if (action == "ally_proposal_enqueue") {
                require(proposals.length()==oldProposals.length()+1 && (0 until oldProposals.length()).all { oldProposals.optJSONObject(it)?.toString()==proposals.optJSONObject(it)?.toString() }) { "Fila anterior deve ser preservada" }
                val newRow = proposals.getJSONObject(proposals.length()-1)
                require(newRow.optString("id")==evidence.optString("proposalId") && newRow.optString("sceneId")==allySceneId(previous) && newRow.optString("suggestion").isNotBlank() && (0 until oldProposals.length()).none { oldProposals.optJSONObject(it)?.optString("id")==newRow.optString("id") }) { "Proposta nova inválida" }
            }
            if (action in setOf("ally_proposal_approve","ally_proposal_reject")) {
                require(proposals.length()==oldProposals.length()) { "Fila de propostas divergente" }
                for (i in 0 until oldProposals.length()) {
                    val old = oldProposals.getJSONObject(i); val updated = proposals.getJSONObject(i)
                    if (old.optString("id")!=evidence.optString("proposalId")) require(old.toString()==updated.toString()) { "Outra proposta foi alterada" }
                }
            }
            if (action == "ally_mode_set") {
                val mode = byMember.optJSONObject(memberId)?.optString("mode")?.uppercase() ?: ""
                require(mode in validModes) { "Modo de controle inválido: $mode" }
            } else if (action == "ally_proposal_enqueue") {
                val mode = byMember.optJSONObject(memberId)?.optString("mode")?.uppercase() ?: "MESTRE"
                require(mode == "MESTRE COM CURADORIA") { "Fila de propostas exige modo MESTRE COM CURADORIA" }
                val propId = evidence.optString("proposalId")
                require(propId.isNotBlank()) { "proposalId obrigatório" }
                val found = (0 until proposals.length()).mapNotNull { proposals.optJSONObject(it) }.any { it.optString("id") == propId && it.optString("memberId") == memberId && it.optString("status") == "pending" }
                require(found) { "Proposta pendente não persistida" }
            } else if (action == "ally_proposal_approve" || action == "ally_proposal_reject") {
                val propId = evidence.optString("proposalId")
                val expectedStatus = if (action == "ally_proposal_approve") "approved" else "rejected"
                val prevProposals = previous.optJSONObject("campaignState")?.optJSONObject("allyControl")?.optJSONArray("proposals") ?: JSONArray()
                val wasPending = (0 until prevProposals.length()).mapNotNull { prevProposals.optJSONObject(it) }.firstOrNull { it.optString("id") == propId && it.optString("memberId")==memberId && it.optString("status") == "pending" }
                val isUpdated = (0 until proposals.length()).mapNotNull { proposals.optJSONObject(it) }.any { it.optString("id") == propId && it.optString("memberId")==memberId && it.optString("status") == expectedStatus && it.optString("sceneId")==wasPending?.optString("sceneId") && it.optString("suggestion")==wasPending?.optString("suggestion") }
                require(wasPending != null && wasPending.optString("sceneId")==allySceneId(previous) && isUpdated) { "Transição de proposta inválida" }
            } else if (action == "ally_action_authorize") {
                val mode = effectiveAllyMode(previous,memberId).uppercase()
                val actor = evidence.optString("actor", "player").lowercase()
                val sceneId = evidence.optString("sceneId")
                val actionText = evidence.optString("actionText")
                val authId = evidence.optString("authId", evidence.optString("proposalId"))
                require(sceneId == allySceneId(previous) && actionText.isNotBlank() && authId.isNotBlank()) { "Autorização exige cena vigente, ação e authId único" }
                val prevUsed = previous.optJSONObject("campaignState")?.optJSONObject("allyControl")?.optJSONArray("usedAuthorizations") ?: JSONArray()
                val afterUsed = allyCtrl.optJSONArray("usedAuthorizations") ?: JSONArray()
                val alreadyUsed = (0 until prevUsed.length()).any { prevUsed.optString(it) == authId }
                require(!alreadyUsed) { "Autorização já consumida; reutilização proibida" }
                val recorded = (0 until afterUsed.length()).any { afterUsed.optString(it) == authId }
                require(recorded && afterUsed.length()==prevUsed.length()+1 && (0 until prevUsed.length()).all { prevUsed.optString(it)==afterUsed.optString(it) }) { "Consumo único da autorização não persistido" }
                if (mode == "EU") require(actor == "player") { "Modo EU permite autorização somente pelo jogador" }
                if (mode == "MESTRE") require(actor == "master") { "Modo MESTRE requer execução do Mestre" }
                if (mode == "MESTRE COM CURADORIA") {
                    val propId = evidence.optString("proposalId")
                    val persistedProps = allyState(previous).getJSONArray("proposals")
                    val approved = (0 until persistedProps.length()).mapNotNull { persistedProps.optJSONObject(it) }.any { it.optString("id") == propId && it.optString("memberId") == memberId && it.optString("status") == "approved" && it.optString("sceneId")==sceneId && it.optString("suggestion")==actionText }
                    require(approved) { "Modo MESTRE COM CURADORIA exige proposta explicitamente aprovada" }
                }
            }
            return
        }
        require(mechanic == "combat") { "Mecânica tipada não suportada" }
        val coreCombatActions = setOf("player_attack", "player_explosive", "explosive_scatter", "player_melee", "player_grab", "player_choke", "player_throw", "player_run", "reload_weapon", "put_out_fire", "use_object", "use_skill", "stabilize", "use_speedheal", "street_drug_administer", "npc_attack", "death_save", "npc_death_save", "initiative", "advance_turn", "end_combat")
        val supplementalCombatActions = setOf(
            "unjam_weapon", "reload_weapon_partial", "breaking_stuff_weapon_accident",
            "black_chrome_4tify_scan", "black_chrome_arachnid_escape", "black_chrome_battery_swap",
            "black_chrome_bmg_bipod", "black_chrome_fangfist_deploy", "black_chrome_fangfist_retract",
            "black_chrome_kleaver_charge_start", "black_chrome_ncpd_crime_database_request",
            "black_chrome_reaver_apply_fluids", "black_chrome_reaver_reload_fluids",
            "black_chrome_recover_dropped_weapon", "black_chrome_rostovic_load_metal",
            "black_chrome_tasmanskiy_klo_toggle", "black_chrome_thrown_attack",
            "black_chrome_weapon_drop_placed", "black_chrome_weapon_mode_switch",
            "black_chrome_white_hornet_mode"
        )
        require(action in coreCombatActions || action in supplementalCombatActions) { "Ação de combate não suportada" }
        val actionBudgetActions = setOf(
            "player_attack", "player_explosive", "explosive_scatter", "player_melee", "player_grab", "player_choke", "player_throw", "player_run", "reload_weapon", "reload_weapon_partial", "unjam_weapon", "put_out_fire", "use_object", "use_skill", "stabilize", "use_speedheal", "street_drug_administer", "breaking_stuff_weapon_accident",
            "black_chrome_arachnid_escape", "black_chrome_battery_swap", "black_chrome_bmg_bipod",
            "black_chrome_fangfist_retract", "black_chrome_kleaver_charge_start",
            "black_chrome_reaver_apply_fluids", "black_chrome_reaver_reload_fluids",
            "black_chrome_recover_dropped_weapon", "black_chrome_rostovic_load_metal",
            "black_chrome_thrown_attack", "black_chrome_weapon_mode_switch"
        )
        if (action in actionBudgetActions && combatFlow(previous).optBoolean("active", false)) {
            require(!combatFlow(previous).optBoolean("playerActionUsed", false)) { "Ação do turno já consumida" }
            require(combatFlow(next).optBoolean("playerActionUsed", false)) { "Ação resolvida sem consumir orçamento do turno" }
        }
        when (action) {
            "street_drug_administer" -> validateStreetDrugAdmin(previous, next, evidence)
            "player_attack" -> {
                val weaponId = evidence.getString("weaponId")
                val spent = evidence.getInt("ammoSpent")
                val targetKey = evidence.getString("targetKey")
                val capacity = weaponMagazine(previous, weaponId)
                require(capacity > 0 && spent in 1..capacity) { "Consumo de munição inválido" }
                if (weaponId.substringBefore("::bc-mode-") == "bow") {
                    val ammoItemId = evidence.getString("ammoItemId")
                    require(inventoryAmmo(next, ammoItemId) == inventoryAmmo(previous, ammoItemId) - spent) { "Flecha não consumida corretamente" }
                } else require(combatAmmo(next, weaponId) == combatAmmo(previous, weaponId) - spent) { "Munição pós-ataque divergente" }
                val before = npcCombatant(previous, targetKey)
                val after = npcCombatant(next, targetKey)
                if (before.length() > 0) {
                    require(after.optInt("hp", Int.MAX_VALUE) <= before.optInt("hp", Int.MAX_VALUE)) { "Ataque não pode curar o alvo" }
                    require(after.optInt("sp", Int.MAX_VALUE) <= before.optInt("sp", Int.MAX_VALUE)) { "Ataque não pode aumentar SP do alvo" }
                }
                val coverId = evidence.optString("coverId")
                if (coverId.isNotBlank()) {
                    val sceneId = evidence.getString("sceneId")
                    val beforeCover = sceneCover(previous, sceneId, coverId)
                    val afterCover = sceneCover(next, sceneId, coverId)
                    val declaredBefore = evidence.getInt("coverBeforeHp")
                    val damage = evidence.getInt("coverDamage")
                    require(afterCover.length() > 0 && declaredBefore > 0 && damage >= 0) { "Estado de cobertura inválido" }
                    if (beforeCover.length() > 0) require(beforeCover.optInt("hp", Int.MIN_VALUE) == declaredBefore) { "HP inicial da cobertura divergente" }
                    require(evidence.getInt("coverAfterHp") == maxOf(0, declaredBefore - damage)) { "Cálculo de cobertura divergente" }
                    require(afterCover.optInt("hp", Int.MIN_VALUE) == evidence.getInt("coverAfterHp")) { "HP persistido da cobertura divergente" }
                    require(afterCover.optBoolean("destroyed", false) == (afterCover.optInt("hp", 0) < 1)) { "Estado destruído da cobertura divergente" }
                }
            }
            "player_grab" -> {
                val targetKey = evidence.getString("targetKey")
                val success = evidence.getBoolean("success")
                require(evidence.getInt("attack") != evidence.getInt("defense") || !success) { "Empate em Grab favorece o defensor" }
                require(success == (evidence.getInt("attack") > evidence.getInt("defense"))) { "Resultado de Grab divergente" }
                if (success) {
                    val grapple = next.optJSONObject("combatState")?.optJSONObject("grapple") ?: error("Estado de Grapple ausente")
                    require(grapple.optBoolean("active", false) && grapple.optString("targetKey") == targetKey) { "Grapple não persistido" }
                    val afterTarget = npcCombatant(next, targetKey)
                    require(afterTarget.optString("grappledBy") == "player" || afterTarget.optBoolean("grappledByPlayer", false)) { "Alvo não marcado como agarrado" }
                }
            }
            "player_choke" -> {
                val targetKey = evidence.getString("targetKey")
                val grapple = previous.optJSONObject("combatState")?.optJSONObject("grapple") ?: error("Grapple ausente")
                require(grapple.optBoolean("active", false) && grapple.optString("targetKey") == targetKey) { "Choke exige alvo agarrado" }
                val beforeTarget = npcCombatant(previous, targetKey); val afterTarget = npcCombatant(next, targetKey)
                val damage = evidence.getInt("damage")
                require(damage >= 0 && evidence.getInt("hpBefore") == beforeTarget.optInt("hp", Int.MIN_VALUE)) { "HP inicial de Choke divergente" }
                require(evidence.getInt("hpAfter") == afterTarget.optInt("hp", Int.MIN_VALUE)) { "HP final de Choke divergente" }
                require(afterTarget.optInt("sp", 0) == beforeTarget.optInt("sp", 0)) { "Choke não pode alterar SP" }
                require(evidence.getInt("consecutiveRounds") >= 1) { "Contagem de Choke inválida" }
            }
            "player_throw" -> {
                val targetKey = evidence.getString("targetKey")
                val grapple = previous.optJSONObject("combatState")?.optJSONObject("grapple") ?: error("Grapple ausente")
                require(grapple.optBoolean("active", false) && grapple.optString("targetKey") == targetKey) { "Throw exige alvo agarrado" }
                val beforeTarget = npcCombatant(previous, targetKey); val afterTarget = npcCombatant(next, targetKey)
                require(evidence.getInt("hpBefore") == beforeTarget.optInt("hp", Int.MIN_VALUE) && evidence.getInt("hpAfter") == afterTarget.optInt("hp", Int.MIN_VALUE)) { "HP de Throw divergente" }
                require(afterTarget.optBoolean("prone", false) && evidence.optBoolean("prone", false)) { "Throw deve deixar o alvo Prone" }
                require(afterTarget.optInt("sp", 0) == beforeTarget.optInt("sp", 0)) { "Throw não pode alterar SP" }
                val nextGrapple = next.optJSONObject("combatState")?.optJSONObject("grapple") ?: JSONObject()
                require(!nextGrapple.optBoolean("active", false)) { "Throw deve encerrar o Grapple" }
            }
            "reload_weapon" -> {
                val weaponId = evidence.getString("weaponId")
                val transferred = evidence.getInt("transferred")
                val returned = evidence.optInt("returned", 0)
                val capacity = weaponMagazine(previous, weaponId)
                require(capacity > 0 && transferred > 0 && returned >= 0) { "Recarga inválida" }
                require(combatAmmo(next, weaponId) == combatAmmo(previous, weaponId) - returned + transferred) { "Carregador pós-recarga divergente" }
                require(combatAmmo(next, weaponId) <= capacity) { "Carregador acima da capacidade" }
                if (!evidence.optBoolean("freeAmmo", false)) {
                    val ammoItemId = evidence.optString("ammoItemId")
                    require(ammoItemId.isNotBlank()) { "Munição de inventário ausente" }
                    val oldAmmoItemId = evidence.optString("oldAmmoItemId")
                    val selectedBefore = inventoryAmmo(previous, ammoItemId)
                    val selectedAfter = inventoryAmmo(next, ammoItemId)
                    if (oldAmmoItemId.isNotBlank() && oldAmmoItemId == ammoItemId) {
                        require(selectedAfter == selectedBefore + returned - transferred) { "Reserva da munição recarregada divergente" }
                    } else {
                        require(selectedAfter == selectedBefore - transferred) { "Reserva da munição recarregada divergente" }
                        if (returned > 0 && oldAmmoItemId.isNotBlank()) require(inventoryAmmo(next, oldAmmoItemId) == inventoryAmmo(previous, oldAmmoItemId) + returned) { "Munição descarregada não retornou ao inventário" }
                    }
                    require(evidence.optString("ammoEffect").isNotBlank()) { "Efeito de munição ausente" }
                }
            }
            "reload_weapon_partial" -> {
                require(evidence.getString("weaponId").isNotBlank()) { "Arma de recarga parcial ausente" }
                val step = evidence.getInt("step"); val required = evidence.getInt("required")
                require(required > 1 && step in 1 until required) { "Etapa de recarga parcial inválida" }
                require(combatAmmo(next, evidence.getString("weaponId")) == combatAmmo(previous, evidence.getString("weaponId"))) { "Recarga parcial não pode transferir munição antes da conclusão" }
            }
            "unjam_weapon" -> {
                require(evidence.getString("weaponId").isNotBlank()) { "Arma emperrada ausente" }
            }
            "explosive_scatter" -> {
                val weaponId = evidence.getString("weaponId")
                require(weaponMagazine(previous, weaponId) > 0 || equipmentItem(weaponId.substringBefore("::bc-mode-"), previous) != null) { "Scatter explosivo inválido" }
                require(evidence.getString("objectId").matches(Regex("""\d+,\d+"""))) { "Célula de scatter inválida" }
            }
            "player_explosive" -> {
                val weaponId = evidence.getString("weaponId")
                val baseId = weaponId.substringBefore("::bc-mode-")
                require(evidence.getInt("ammoSpent") == 1) { "Explosivo consome uma munição" }
                require(evidence.optInt("areaCells", 25) in setOf(0, 25)) { "Área explosiva inválida" }
                require(evidence.optInt("damageDice", 0) >= 0) { "Dados explosivos inválidos" }
                if (evidence.optBoolean("thrown", false)) {
                    require(inventoryQuantity(next, baseId) == inventoryQuantity(previous, baseId) - 1) { "Explosivo arremessado não consumido" }
                } else {
                    require(weaponMagazine(previous, weaponId) > 0) { "Arma explosiva sem carregador validado" }
                    require(combatAmmo(next, weaponId) == combatAmmo(previous, weaponId) - 1) { "Munição explosiva divergente" }
                }
            }
            "player_run" -> {
                require(evidence.getInt("moveAllowance") > 0) { "Run sem orçamento de movimento" }
                require(combatFlow(next).optBoolean("playerActionUsed", false)) { "Run deve consumir a Ação" }
            }
            "put_out_fire" -> {
                require(!combatPlayer(next).optBoolean("burning", false)) { "Apagar fogo deve remover Burning" }
            }
            "use_object", "use_skill" -> {
                require(evidence.optString("objectId").isNotBlank() || evidence.optString("skill").isNotBlank()) { "Interação sem alvo mecânico" }
            }
            "breaking_stuff_weapon_accident" -> {
                require(evidence.optString("source").contains("Breaking", ignoreCase = true)) { "Fonte Breaking Your Stuff ausente" }
                require(evidence.optString("weaponId").isNotBlank()) { "Arma do acidente ausente" }
            }
            "black_chrome_4tify_scan", "black_chrome_ncpd_crime_database_request",
            "black_chrome_arachnid_escape", "black_chrome_battery_swap", "black_chrome_bmg_bipod",
            "black_chrome_fangfist_deploy", "black_chrome_fangfist_retract", "black_chrome_kleaver_charge_start",
            "black_chrome_reaver_apply_fluids", "black_chrome_reaver_reload_fluids",
            "black_chrome_recover_dropped_weapon", "black_chrome_rostovic_load_metal",
            "black_chrome_tasmanskiy_klo_toggle", "black_chrome_thrown_attack",
            "black_chrome_weapon_drop_placed", "black_chrome_weapon_mode_switch", "black_chrome_white_hornet_mode" -> {
                require(evidence.optString("source").contains("Black Chrome", ignoreCase = true) || evidence.optString("source").contains("Cyberpunk RED Core", ignoreCase = true)) { "Fonte Black Chrome/Core ausente" }
                if (action !in setOf("black_chrome_4tify_scan", "black_chrome_ncpd_crime_database_request", "black_chrome_arachnid_escape")) require(evidence.optString("weaponId").isNotBlank()) { "Arma Black Chrome ausente" }
            }
            "player_melee" -> {
                val targetKey = evidence.getString("targetKey")
                require(evidence.getString("mode") in setOf("brawling", "melee_weapon")) { "Modo corpo a corpo inválido" }
                require(evidence.getInt("attacks") in 1..2) { "ROF corpo a corpo inválido" }
                val before = npcCombatant(previous, targetKey)
                val after = npcCombatant(next, targetKey)
                require(after.length() > 0) { "Alvo corpo a corpo ausente" }
                if (before.length() > 0) {
                    require(after.optInt("hp", Int.MAX_VALUE) <= before.optInt("hp", Int.MAX_VALUE)) { "Corpo a corpo não pode curar o alvo" }
                    require(after.optInt("sp", Int.MAX_VALUE) <= before.optInt("sp", Int.MAX_VALUE)) { "Corpo a corpo não pode aumentar SP do alvo" }
                }
            }
            "stabilize" -> {
                val before = combatPlayer(previous)
                val after = combatPlayer(next)
                require(before.length() > 0 && after.length() > 0) { "Estado médico ausente" }
                require(before.optInt("hp", 0) < before.optInt("maxHp", 0)) { "Estabilização exige ferimento" }
                if (evidence.getBoolean("success")) {
                    require(after.optBoolean("stabilized", false)) { "Sucesso deve marcar estabilização" }
                    val expectedHp = if (before.optInt("hp", 0) < 1) 1 else before.optInt("hp", 0)
                    require(after.optInt("hp", Int.MIN_VALUE) == expectedHp) { "HP pós-estabilização divergente" }
                } else {
                    require(after.optInt("hp", Int.MIN_VALUE) == before.optInt("hp", 0)) { "Falha não pode alterar HP" }
                }
            }
            "use_speedheal" -> {
                require(previous.optString("role") == "medtech" && next.optString("role") == "medtech") { "Somente Medtech administra Fármacos" }
                require(evidence.getString("itemId") == "speedheal") { "Fármaco inválido" }
                val before = combatPlayer(previous)
                val after = combatPlayer(next)
                require(before.length() > 0 && after.length() > 0) { "Estado médico ausente" }
                val hpBefore = before.optInt("hp", 0)
                val maxHp = before.optInt("maxHp", previous.optJSONObject("derived")?.optInt("maxHp", 0) ?: 0)
                require(hpBefore in 1 until maxHp) { "Speedheal exige alvo ferido, mas não mortalmente" }
                val day = evidence.getInt("day")
                val previousDay = previous.optJSONObject("combatState")?.optJSONObject("pharmaceuticals")?.optInt("speedhealLastDay", Int.MIN_VALUE) ?: Int.MIN_VALUE
                val nextDay = next.optJSONObject("combatState")?.optJSONObject("pharmaceuticals")?.optInt("speedhealLastDay", Int.MIN_VALUE) ?: Int.MIN_VALUE
                require(previousDay != day && nextDay == day) { "Limite diário do Speedheal violado" }
                val stats = previous.optJSONObject("stats") ?: JSONObject()
                val expectedHp = minOf(maxHp, hpBefore + stats.optInt("BODY", 0) + stats.optInt("WILL", 0))
                require(after.optInt("hp", Int.MIN_VALUE) == expectedHp) { "Cura do Speedheal divergente" }
                require(inventoryQuantity(previous, "speedheal") > 0 && inventoryQuantity(next, "speedheal") == inventoryQuantity(previous, "speedheal") - 1) { "Consumo do Speedheal divergente" }
            }
            "npc_attack" -> {
                val npcId = evidence.optString("npcId")
                if (npcId.isNotBlank() && allyState(previous).optJSONObject("byMember")?.has(npcId)==true)
                    require(effectiveAllyMode(previous,npcId)=="MESTRE") { "Turno automático proibido para aliado controlado pelo jogador" }
                val before = combatPlayer(previous)
                val after = combatPlayer(next)
                require(after.optInt("hp", Int.MAX_VALUE) <= before.optInt("hp", Int.MAX_VALUE)) { "NPC não pode curar o personagem" }
                require(after.optInt("sp", Int.MAX_VALUE) <= before.optInt("sp", Int.MAX_VALUE)) { "NPC não pode aumentar SP do personagem" }
                val coverId = evidence.optString("coverId")
                if (coverId.isNotBlank()) {
                    val sceneId = evidence.getString("sceneId")
                    val beforeCover = sceneCover(previous, sceneId, coverId)
                    val afterCover = sceneCover(next, sceneId, coverId)
                    val declaredBefore = evidence.getInt("coverBeforeHp")
                    val damage = evidence.getInt("coverDamage")
                    if (beforeCover.length() > 0) require(beforeCover.optInt("hp", Int.MIN_VALUE) == declaredBefore) { "HP inicial da cobertura divergente" }
                    require(afterCover.length() > 0 && afterCover.optInt("hp", Int.MIN_VALUE) == maxOf(0, declaredBefore - damage)) { "Dano do NPC na cobertura divergente" }
                    require(afterCover.optBoolean("destroyed", false) == (afterCover.optInt("hp", 0) < 1)) { "Estado destruído da cobertura divergente" }
                }
            }
            "death_save" -> {
                val before = combatPlayer(previous)
                val after = combatPlayer(next)
                require(before.optInt("hp", 1) < 1 && after.optInt("hp", 1) < 1) { "Death Save exige ferimento mortal" }
                require(after.optInt("deathSavePenalty", 0) == before.optInt("deathSavePenalty", 0) + 1) { "Penalidade de Death Save divergente" }
                if (!evidence.getBoolean("success")) require(after.optBoolean("dead", false)) { "Falha no Death Save deve matar" }
            }
            "npc_death_save" -> {
                val key = evidence.getString("targetKey")
                val before = npcCombatant(previous, key)
                val after = npcCombatant(next, key)
                require(before.optInt("hp", 1) < 1 && after.optInt("hp", 1) < 1) { "Death Save de NPC exige ferimento mortal" }
                require(after.optInt("deathSavePenalty", 0) == before.optInt("deathSavePenalty", 0) + 1) { "Penalidade de Death Save do NPC divergente" }
                if (!evidence.getBoolean("success")) require(after.optBoolean("dead", false)) { "Falha no Death Save do NPC deve matar" }
            }
        }
    }

    private fun canonicalResolution(
        requestId: String,
        mechanic: String,
        action: String,
        outcome: String,
        ruleRefs: JSONArray,
        effects: JSONArray,
    ): JSONObject = JSONObject()
        .put("resolution_id", "$requestId:resolution")
        .put("command_id", requestId)
        .put("system_id", SYSTEM_ID)
        .put("system_version", SYSTEM_VERSION)
        .put("family", SYSTEM_ID)
        .put("source", "rules_kernel")
        .put("mechanic", mechanic)
        .put("action", action)
        .put("requirement", "resolved")
        .put("outcome", outcome)
        .put("rule_refs", ruleRefs)
        .put("effects", effects)

    fun saveCharacter(characterId: String, characterJson: String): JSONObject = synchronized(canonicalTurnLock) {
        require(characterId.isNotBlank()) { "characterId obrigatório" }
        val character = JSONObject(characterJson)
        require(character.optString("characterId", characterId) == characterId) { "characterId divergente" }
        character.put("characterId", characterId)

        val existingRaw = storedCharacter(characterId)
        val existingObj = existingRaw?.let { runCatching { JSONObject(it) }.getOrNull() }
        val expectedStateVersion = character.optLong("_expectedStateVersion", character.optLong("stateVersion", -1L))
        if (expectedStateVersion >= 0L && existingObj != null) {
            val currentVersion = existingObj.optLong("stateVersion", 0L)
            if (currentVersion > 0L && currentVersion != expectedStateVersion) {
                return JSONObject()
                    .put("ok", false)
                    .put("resolved", false)
                    .put("blocked", true)
                    .put("reason", "CAS_STATE_VERSION_CONFLICT")
                    .put("expectedStateVersion", expectedStateVersion)
                    .put("actualStateVersion", currentVersion)
            }
        }
        val expectedJacketRev = character.optInt("_expectedJacketRevision", -1)
        if (expectedJacketRev >= 0 && existingObj != null) {
            val currentJacketRev = existingObj.optJSONObject("campaignState")
                ?.optJSONObject("theJacket")?.optInt("revision", 0) ?: 0
            if (currentJacketRev != expectedJacketRev) {
                return JSONObject()
                    .put("ok", false)
                    .put("resolved", false)
                    .put("blocked", true)
                    .put("reason", "CAS_JACKET_REVISION_CONFLICT")
                    .put("expectedJacketRevision", expectedJacketRev)
                    .put("actualJacketRevision", currentJacketRev)
            }
        }
        character.remove("_expectedStateVersion")
        character.remove("_expectedJacketRevision")

        if (existingObj != null && existingObj.optLong("stateVersion", 0L) > 0L && !CpredCampaignLedger.sameProgression(existingObj, character)) {
            return JSONObject()
                .put("ok", false)
                .put("resolved", false)
                .put("blocked", true)
                .put("reason", "UNAUTHORIZED_PROGRESSION_CHANGE")
        }
        if (existingObj != null && existingObj.optLong("stateVersion", 0L) > 0L) {
            val prevTherapy = existingObj.optJSONObject("campaignState")?.optJSONObject("therapy")?.toString() ?: "{}"
            val nextTherapy = character.optJSONObject("campaignState")?.optJSONObject("therapy")?.toString() ?: "{}"
            if (prevTherapy != nextTherapy) {
                return JSONObject()
                    .put("ok", false)
                    .put("resolved", false)
                    .put("blocked", true)
                    .put("reason", "UNAUTHORIZED_THERAPY_MUTATION")
            }
            val prevAlly = allyState(existingObj).toString()
            val nextAlly = allyState(character).toString()
            if (prevAlly != nextAlly) {
                return JSONObject()
                    .put("ok", false)
                    .put("resolved", false)
                    .put("blocked", true)
                    .put("reason", "UNAUTHORIZED_ALLY_CONTROL_MUTATION")
            }
        }

        val priorVersion = existingObj?.optLong("stateVersion", 0L) ?: 0L
        val nextVersion = maxOf(priorVersion + 1L, character.optLong("stateVersion", 1L))
        character.put("stateVersion", nextVersion)

        val requestId = "character-${UUID.randomUUID()}"
        val effects = JSONArray()
            .put(JSONObject()
                .put("type", "player_state_set")
                .put("path", "characters.${canonicalCharacterKey(characterId)}")
                .put("value", character))
            .put(JSONObject()
                .put("type", "player_state_set")
                .put("path", "activeCharacterId")
                .put("value", characterId))
        val committed = canonicalTurn(JSONObject()
            .put("text", "Persistir ficha canônica de ${character.optString("name", "Edgerunner")}")
            .put("request_id", requestId)
            .put("mechanical", true)
            .put("importance", "normal")
            .put("input_channel", "GM_HELP")
            .put("defer_narrative", true)
            .put("resolution", canonicalResolution(
                requestId = requestId,
                mechanic = "character_state",
                action = "save_character",
                outcome = "committed",
                ruleRefs = JSONArray().put("barbara://cyberpunk-red/character/v1"),
                effects = effects,
            )))

        val result = committed.optJSONObject("result") ?: JSONObject()
        val finalStateVersion = result.optLong("state_version", nextVersion).let { if (it > 0L) maxOf(it, nextVersion) else nextVersion }
        character.put("stateVersion", finalStateVersion)
        runBlocking(Dispatchers.IO) {
            characters.upsert(CyberpunkCharacterEntity(characterId, character.toString(), System.currentTimeMillis()))
        }
        prefs.edit().putString("activeCharacterId", characterId).commit()
        return JSONObject()
            .put("ok", true)
            .put("resolved", true)
            .put("mode", "barbara-platform-canonical")
            .put("projection", "room-read-model")
            .put("characterId", characterId)
            .put("stateVersion", finalStateVersion)
            .put("transactionId", result.optString("transaction_id"))
    }

    fun commitCharacterMechanic(payload: JSONObject): JSONObject = commitCharacterMechanicInternal(payload, false)

    private fun commitCharacterMechanicInternal(payload: JSONObject, executingAllyTurn: Boolean): JSONObject = synchronized(canonicalTurnLock) {
        val characterId = payload.getString("characterId")
        val mechanic = payload.getString("mechanic")
        val action = payload.getString("action")
        if (action == "ally_action_authorize") require(executingAllyTurn) { "Autorização só pode ser consumida ao executar a ação" }
        val evidence = payload.getJSONObject("evidence")
        val previous = storedCharacter(characterId)?.let(::JSONObject) ?: error("Personagem canônico inexistente")
        var character = JSONObject(payload.getJSONObject("character").toString())
        require(character.optString("characterId") == characterId) { "characterId divergente" }
        val expected = character.optLong("_expectedStateVersion",character.optLong("stateVersion",-1L))
        val actual = previous.optLong("stateVersion",0L)
        if (expected >= 0L && actual > 0L && expected != actual)
            return JSONObject().put("ok",false).put("resolved",false).put("blocked",true).put("reason","CAS_STATE_VERSION_CONFLICT")
                .put("expectedStateVersion",expected).put("actualStateVersion",actual)
        if(mechanic=="progression" && action=="award_session_ip"){
            // Award is a separate explicit adjudication operation, never an adventure narrator action.
            val award=CpredCampaignLedger.awardSession(previous,evidence)
            if(!award.optBoolean("ok"))return award
            if(award.optBoolean("replayed"))return award
            character=award.getJSONObject("character")
        } else {
            if(!CpredCampaignLedger.sameProgression(previous,character))
                return JSONObject().put("ok",false).put("resolved",false).put("blocked",true).put("reason","UNAUTHORIZED_PROGRESSION_CHANGE")
            if (mechanic != "ally_control") require(allyState(previous).toString() == allyState(character).toString()) { "Mudança de controle de aliados fora de transação autorizada" }
            if (mechanic != "therapy") require((previous.optJSONObject("campaignState")?.optJSONObject("therapy")?.toString() ?: "{}") == (character.optJSONObject("campaignState")?.optJSONObject("therapy")?.toString() ?: "{}")) { "Mudança de terapia fora de transação autorizada" }
            validateMechanicTransition(previous, character, mechanic, action, evidence)
        }
        character.remove("_expectedStateVersion")
        character.put("stateVersion",actual+1L)
        val requestId = "mechanic-${UUID.randomUUID()}"
        val ruleRef = when (mechanic) {
            "progression" -> "cpred-core-v1.25://improvement-points"
            "single_player_mode" -> "cpred-single-player-mode-v1.0://oracle-mission-beats-morale-clocks"
            "interface_red_vol5" -> "cpred-interface-red-vol5-v1.1://investigation-cyberpets-screamsheet-agents-derby"
            "hope_reborn" -> "cpred-hope-reborn-v1.1://campaign-hacking-agents-roller-derby"
            "street_stories" -> "cpred-tales-of-the-red-street-stories-v1.2://missions-world-offscreen"
            "mobility" -> "cpred-cyberchairs-v1.1://mobility"
            "hardened_adversaries" -> "cpred-hardened-adversaries-2021://mooks-lieutenants"
            "old_guns" -> "cpred-old-guns-never-die-2020://conversion"
            "npc" -> when {
                action == "atlas_population_spawn" -> "braseiro://atlas-contextual-population-r4.97"
                action.startsWith("everyday_people_") -> "cpred-everyday-people-v1.01://night-city-citizens"
                action.startsWith("gang_guide_") -> "cpred-night-city-gang-guide-v1.0://gangs-base-members"
                action == "fast_and_furriest_spawn" -> "cpred-fast-and-furriest-2021://lieutenant-profiles"
                else -> "cpred-danger-gal-dossier-v1.1://named-adversaries"
            }
            "mission" -> "cpred-going-quiet-v1.1://stealth-operations"
            "world" -> if (action == "night_city_weather") "cpred-night-city-weather://weather" else "cpred-no-place-like-home-v1.0://headquarters"
            "downtime" -> if (action.startsWith("salvage_")) "cpred-salvaging-night-city://downtime" else "cpred-no-place-like-home-v1.0://headquarters"
            "interface_red" -> "cpred-interface-red://runtime"
            "therapy" -> "cpred-core-v1.25://therapy"
            "ally_control" -> "cpred-core-v1.25://party-control"
            else -> "cpred-core-v1.25://friday-night-firefight"
        }
        val ruleRefs = JSONArray().put(ruleRef)
        val audit = JSONObject()
            .put("requestId", requestId)
            .put("mechanic", mechanic)
            .put("action", action)
            .put("evidence", JSONObject(evidence.toString()))
            .put("ruleRefs", ruleRefs)
            .put("committedAtEpochMs", System.currentTimeMillis())
        val combatState = character.optJSONObject("combatState") ?: JSONObject().also { character.put("combatState", it) }
        combatState.put("lastResolution", audit)
        val effects = JSONArray()
            .put(JSONObject().put("type", "player_state_set").put("path", "characters.${canonicalCharacterKey(characterId)}").put("value", character))
            .put(JSONObject().put("type", "player_state_set").put("path", "activeCharacterId").put("value", characterId))
        // The local VTT resolves combat itself; one return to the player via advance_turn is one RED round.
        // Advance the Motor Barbara canonical game_time here so timed effects never freeze during local combat.
        if (mechanic == "combat" && action == "advance_turn") {
            effects.put(JSONObject().put("type", "time_advance").put("unit", "round").put("amount", 1))
        }
        if (mechanic == "interface_red" && action == "pharmaceutical_synthesize") {
            effects.put(JSONObject().put("type", "time_advance").put("unit", "minute").put("amount", 60))
        }
        if (mechanic == "hope_reborn" && action == "hope_agent_hack") {
            effects.put(JSONObject().put("type", "time_advance").put("unit", "minute").put("amount", 1))
        }
        if (mechanic == "hope_reborn" && action == "hope_agent_command") {
            val secs = evidence.optInt("durationSeconds", 0)
            if (secs >= 60 && secs % 60 == 0) effects.put(JSONObject().put("type", "time_advance").put("unit", "minute").put("amount", secs / 60))
        }
        if (mechanic == "hope_reborn" && action == "hope_agent_reboot") {
            effects.put(JSONObject().put("type", "time_advance").put("unit", "minute").put("amount", 5))
        }
        if (mechanic == "therapy" && action == "therapy_resolve") {
            val elapsedBefore = normalizedWorldClock(previous).optLong("elapsedMinutes",0L)
            val elapsedAfter = normalizedWorldClock(character).optLong("elapsedMinutes",0L)
            val delta = elapsedAfter-elapsedBefore
            require(delta in 0L..10080L) { "Intervalo de terapia inválido" }
            if (delta > 0L) effects.put(JSONObject().put("type","time_advance").put("unit","minute").put("amount",delta.toInt()))
            expireStreetDrugsForClock(character, elapsedAfter)
        }
        if (mechanic == "downtime" && action in setOf("salvage_complete", "no_place_like_home_practice")) {
            val days = evidence.optInt("days", 0)
            if (days > 0) effects.put(JSONObject().put("type", "time_advance").put("unit", "day").put("amount", days))
        }
        val committed = canonicalTurn(JSONObject()
            .put("text", "Resolver $mechanic/$action para ${character.optString("name", "Edgerunner")}")
            .put("request_id", requestId)
            .put("mechanical", true)
            .put("importance", "high")
            .put("input_channel", "GM_HELP")
            .put("defer_narrative", true)
            .put("resolution", canonicalResolution(requestId, mechanic, action, "committed", ruleRefs, effects)))
        runBlocking(Dispatchers.IO) {
            characters.upsert(CyberpunkCharacterEntity(characterId, character.toString(), System.currentTimeMillis()))
        }
        val result = committed.optJSONObject("result") ?: JSONObject()
        val response = JSONObject().put("ok", true).put("mode", "barbara-platform-typed-mechanic")
             .put("characterId", characterId).put("stateVersion", character.getLong("stateVersion"))
            .put("transactionId", result.optString("transaction_id"))
        if(mechanic=="progression") response.put("improvementPoints",character.optInt("improvementPoints"))
            .put("receipt",character.getJSONObject("campaignState").getJSONObject("sessionIpReceiptsV1").getJSONObject(evidence.getString("sessionId")))
        canonicalGameTimeSeconds(committed)?.let { seconds ->
            syncCharacterClockProjection(characterId, seconds, requestId, result)?.let { response.put("worldTimeAdvance", it) }
        }
        return response
    }

    /** Player fiction/action channel. Mechanics may return a WAITING_* phase. */
    fun playerAction(payload: JSONObject): JSONObject = submitTurn(payload, "PLAYER_ACTION")

    /** Rules/help channel. It never bypasses the same durable World transaction boundary. */
    fun gmHelp(payload: JSONObject): JSONObject = submitTurn(payload, "GM_HELP")

    private fun manualEvidenceProjection(committed: JSONObject): JSONObject? {
        val result = committed.optJSONObject("result") ?: return null
        val evidence = result.optJSONObject("narrative_input")?.optJSONArray("evidence") ?: return null
        if (evidence.length() == 0) return null
        val sources = result.optJSONObject("master_evidence")?.optJSONArray("sources") ?: JSONArray()
        val sourcePages = mutableMapOf<String, Int>()
        for (index in 0 until sources.length()) {
            val source = sources.optJSONObject(index) ?: continue
            source.optInt("page", -1).takeIf { it > 0 }?.let { sourcePages[source.optString("source_id")] = it }
        }
        val citations = JSONArray()
        val excerpts = mutableListOf<String>()
        for (index in 0 until minOf(evidence.length(), 4)) {
            val row = evidence.optJSONObject(index) ?: continue
            val sourceId = row.optString("source_id")
            val page = sourcePages[sourceId]
            val sourceLabel = sourceId.substringAfterLast('/').ifBlank { sourceId }
            val text = row.optString("text").replace(Regex("\\s+"), " ").trim().take(700)
            if (text.isBlank()) continue
            excerpts += "${excerpts.size + 1}. $text\n— $sourceLabel${page?.let { ", p. $it" } ?: ""}"
            citations.put(JSONObject().put("sourceId", sourceId).put("page", page ?: JSONObject.NULL))
        }
        if (excerpts.isEmpty()) return null
        return JSONObject()
            .put("mode", "deterministic-local-evidence")
            .put("text", "Trechos localizados no corpus autorizado:\n\n${excerpts.joinToString("\n\n")}")
            .put("citations", citations)
            .put("insufficientEvidence", result.optJSONObject("retrieval")?.optBoolean("insufficient_evidence", false) ?: false)
    }

    private fun allyState(c: JSONObject): JSONObject {
        val raw = c.optJSONObject("campaignState")?.optJSONObject("allyControl") ?: JSONObject()
        return JSONObject(raw.toString()).put("byMember",raw.optJSONObject("byMember") ?: JSONObject())
            .put("proposals",raw.optJSONArray("proposals") ?: JSONArray())
            .put("usedAuthorizations",raw.optJSONArray("usedAuthorizations") ?: JSONArray())
    }

    private fun allySceneId(c: JSONObject): String {
        val p = c.optJSONObject("worldPosition") ?: JSONObject()
        return listOf("sceneId","poiCode","district").map { p.optString(it,"") }.firstOrNull { it.isNotBlank() && it != "null" } ?: "street"
    }

    private fun effectiveAllyMode(c: JSONObject, memberId: String): String =
        allyState(c).optJSONObject("byMember")?.optJSONObject(memberId)?.optString("mode")?.takeIf { it.isNotBlank() }
            ?: c.optJSONObject("campaignState")?.optJSONObject("session")?.optString("allyControlMode","MESTRE") ?: "MESTRE"

    private fun consumeAllyCommand(payload: JSONObject, inputChannel: String, text: String): JSONObject? {
        val cmd = payload.optJSONObject("allyCommand") ?: run {
            require(!text.startsWith("[ALIADO ")) { "Ação de aliado exige comando estruturado" }
            return null
        }
        require(inputChannel == "PLAYER_ACTION") { "Comandos de aliados exigem canal de jogador" }
        val characterId = payload.getString("characterId")
        require(characterId == activeCharacterId()) { "Personagem ativo mudou" }
        val current = storedCharacter(characterId)?.let(::JSONObject) ?: error("Personagem não encontrado")
        val memberId = cmd.getString("memberId")
        val actionText = cmd.getString("actionText").trim()
        val authId = cmd.getString("authId")
        val sceneId = cmd.getString("sceneId")
        require(memberId.isNotBlank() && actionText.isNotBlank() && authId.isNotBlank() && text == "[ALIADO $memberId] $actionText") { "Texto do comando não corresponde à autorização" }
        require(sceneId == allySceneId(current)) { "Cena da autorização mudou" }
        val ctrl = allyState(current)
        require(ctrl.optJSONObject("byMember")?.has(memberId) == true || storedCharacter(memberId) != null) { "Aliado não vinculado" }
        val mode = effectiveAllyMode(current, memberId)
        require(mode == "EU" || mode == "MESTRE COM CURADORIA") { "Personagem é controlado pelo Mestre" }
        if (mode == "MESTRE COM CURADORIA") {
            val proposalId = cmd.getString("proposalId")
            require(authId == proposalId) { "Identidade da autorização divergente" }
            val props = ctrl.getJSONArray("proposals")
            val proposal = (0 until props.length()).mapNotNull { props.optJSONObject(it) }.firstOrNull { it.optString("id")==proposalId }
                ?: error("Proposta inexistente")
            require(proposal.optString("status")=="approved" && proposal.optString("memberId")==memberId &&
                proposal.optString("sceneId")==sceneId && proposal.optString("suggestion")==actionText) { "Ação não aprovada nesta cena" }
        }
        val used = ctrl.getJSONArray("usedAuthorizations")
        require((0 until used.length()).none { used.optString(it)==authId }) { "Autorização já consumida" }
        used.put(authId)
        campaignStateOf(current).put("allyControl",ctrl)
        val evidence = JSONObject(cmd.toString()).put("actor","player")
        val committed = commitCharacterMechanicInternal(JSONObject().put("characterId",characterId).put("mechanic","ally_control")
            .put("action","ally_action_authorize").put("character",current).put("evidence",evidence), true)
        require(committed.optBoolean("ok",false)) { "Motor recusou autorização" }
        return committed
    }

    private fun submitTurn(payload: JSONObject, inputChannel: String): JSONObject = synchronized(canonicalTurnLock) {
        val text = payload.optString("text").trim()
        require(text.isNotEmpty()) { "Texto da ação obrigatório" }
        val allyReceipt = consumeAllyCommand(payload,inputChannel,text)
        val worldContext = payload.optString("worldContext").trim().take(12000)
        val narrationDirective = if (inputChannel == "PLAYER_ACTION") """
            |INSTRUÇÃO DE NARRAÇÃO: responda em PT-BR natural como Mestre de RPG. Para ações importantes, produza narração substancial, sensorial e contínua, sem truncar em um parágrafo curto. Mostre o que o personagem percebe, NPCs agindo por objetivos próprios, ambiente, horário, clima e consequências do mundo quando forem relevantes. Não determine sentimentos, pensamentos ou decisões internas do personagem do jogador. Termine a cena com uma abertura explícita e contextual para a decisão do jogador, como “O que você faz?”, sem decidir por ele.
        """.trimMargin() else ""
        val enrichedText = buildString {
            append(text)
            if (worldContext.isNotBlank()) {
                append("\n\n--- CONTEXTO INTERNO DO MUNDO VIVO ---\n")
                append(worldContext)
                append("\n--- FIM DO CONTEXTO INTERNO ---")
            }
            if (narrationDirective.isNotBlank()) {
                append("\n\n")
                append(narrationDirective)
            }
        }
        val request = JSONObject()
            .put("text", enrichedText)
            .put("request_id", payload.optString("request_id").takeIf { it.isNotBlank() } ?: "turn-${UUID.randomUUID()}")
            .put("mechanical", payload.optBoolean("mechanical", false))
            .put("importance", payload.optString("importance", "normal"))
            .put("input_channel", inputChannel)
            .put("defer_narrative", payload.optBoolean("defer_narrative", false))
        payload.optJSONObject("resolution")?.let { request.put("resolution", it) }
        payload.optString("resume_action_id").takeIf { it.isNotBlank() }?.let { request.put("resume_action_id", it) }
        payload.optLong("expected_state_version", -1L).takeIf { it >= 0L }?.let { request.put("expected_state_version", it) }
        val committed = canonicalTurn(request)
        val response = JSONObject(committed.toString()).put("ok", true).put("mode", "barbara-platform-canonical")
        val characterId = payload.optString("characterId").takeIf { it.isNotBlank() } ?: activeCharacterId()
        val canonicalSeconds = canonicalGameTimeSeconds(committed)
        if (characterId != null && canonicalSeconds != null) {
            syncCharacterClockProjection(characterId, canonicalSeconds, request.getString("request_id"), committed.optJSONObject("result") ?: JSONObject())
                ?.let { response.put("worldTimeAdvance", it) }
        }
        if (inputChannel == "GM_HELP") manualEvidenceProjection(committed)?.let { response.put("manualAnswer", it) }
        allyReceipt?.let { response.put("allyAuthorization", it) }
        response
    }

    fun createWorldBackup(label: String): JSONObject {
        val safe = label.trim().ifBlank { "manual" }.replace(Regex("[^a-zA-Z0-9._-]+"), "_").take(80)
        val dir = backupDirectory()
        val target = File(dir, "${System.currentTimeMillis()}_${safe}.barbara-world.zip")
        val out = gateway.platformBackupWorld(activeWorldId(), target.absolutePath)
        return JSONObject(out.toString())
            .put("ok", true)
            .put("mode", "barbara-world-backup-v1")
            .put("name", target.name)
            .put("label", safe)
    }

    fun listWorldBackups(): JSONArray {
        val dir = backupDirectory()
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".barbara-world.zip") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
        return JSONArray().also { out ->
            files.forEach { file ->
                val label = file.name.substringAfter('_').removeSuffix(".barbara-world.zip").replace('_', ' ')
                out.put(JSONObject()
                    .put("name", file.name)
                    .put("label", label)
                    .put("size", file.length())
                    .put("modifiedAtEpochMs", file.lastModified()))
            }
        }
    }

    private fun backupDirectory(): File = File(context.filesDir, "barbara-world-backups").apply { mkdirs() }

    private fun backupFile(name: String): File {
        require(name.matches(Regex("[a-zA-Z0-9._-]{1,180}\\.barbara-world\\.zip"))) { "Nome de backup inválido" }
        val dir = backupDirectory().canonicalFile
        val file = File(dir, name).canonicalFile
        require(file.parentFile == dir && file.isFile) { "Backup inexistente" }
        return file
    }

    private fun backupCharacterProjection(file: File): Pair<String?, List<JSONObject>> = ZipFile(file).use { archive ->
        val entry = archive.getEntry("campaign.json") ?: error("Backup sem campaign.json")
        val campaign = archive.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
        val playerState = campaign.getJSONObject("state").optJSONObject("player_state") ?: JSONObject()
        val activeId = playerState.optString("activeCharacterId").takeIf { it.isNotBlank() }
        val charactersObject = playerState.optJSONObject("characters") ?: JSONObject()
        val restored = mutableListOf<JSONObject>()
        val keys = charactersObject.keys()
        while (keys.hasNext()) {
            val character = charactersObject.optJSONObject(keys.next()) ?: continue
            if (!character.optBoolean("deleted", false) && character.optString("characterId").isNotBlank()) restored += JSONObject(character.toString())
        }
        activeId to restored
    }

    fun restoreWorldBackup(name: String): JSONObject = synchronized(canonicalTurnLock) {
        val file = backupFile(name)
        val (savedActiveId, restoredCharacters) = backupCharacterProjection(file)
        val suffix = UUID.randomUUID().toString().replace("-", "").take(12)
        val targetWorldId = "cpred-restore-$suffix"
        val targetCampaignId = "cpred-restore-campaign-$suffix"
        val previousWorldId = activeWorldId()
        val restored = gateway.platformRestoreWorld(file.absolutePath, targetWorldId, targetCampaignId)
        gateway.platformStopWorld(previousWorldId)
        prefs.edit().putString("activeWorldId", targetWorldId).apply()

        runBlocking(Dispatchers.IO) {
            restoredCharacters.forEach { character ->
                val id = character.getString("characterId")
                characters.upsert(CyberpunkCharacterEntity(id, character.toString(), System.currentTimeMillis()))
            }
        }
        val active = restoredCharacters.firstOrNull { it.optString("characterId") == savedActiveId }
            ?: restoredCharacters.firstOrNull()
        active?.optString("characterId")?.takeIf { it.isNotBlank() }?.let { id ->
            prefs.edit().putString("activeCharacterId", id).apply()
        }
        ensureAtlasVtt()
        JSONObject(restored.toString())
            .put("ok", true)
            .put("mode", "barbara-world-restore-v1")
            .put("worldId", targetWorldId)
            .put("sourceBackup", name)
            .put("character", active)
    }

    fun deleteWorldBackup(name: String): JSONObject {
        val file = backupFile(name)
        require(file.delete()) { "Não foi possível excluir o backup" }
        return JSONObject().put("ok", true).put("name", name)
    }

    private fun ensureActiveWorldSelection() {
        val worlds = gateway.platformWorlds()
        val ids = (0 until worlds.length())
            .mapNotNull { worlds.optJSONObject(it)?.optString("world_id") }
            .toSet()
        if (!prefs.getBoolean("v4WorldSelected", false) || activeWorldId() !in ids) {
            prefs.edit().putString("activeWorldId", WORLD_ID).putBoolean("v4WorldSelected", true).apply()
        }
    }

    fun activeWorldId(): String = prefs.getString("activeWorldId", WORLD_ID)
        ?.takeIf { it.matches(Regex("[a-zA-Z0-9._-]{1,120}")) }
        ?: WORLD_ID

    fun activeCharacterId(): String? = prefs.getString("activeCharacterId", null)

    private fun storedCharacter(characterId: String): String? = runBlocking(Dispatchers.IO) {
        characters.get(characterId)?.characterJson
    }


    fun listCharacters(): JSONObject = synchronized(canonicalTurnLock) {
        val rows = runBlocking(Dispatchers.IO) { characters.list() }
        val items = JSONArray()
        rows.forEach { row ->
            val c = JSONObject(row.characterJson)
            if (!c.optBoolean("deleted", false)) items.put(c)
        }
        JSONObject().put("ok", true).put("characters", items)
    }

    fun deleteCharacter(characterId: String): JSONObject = synchronized(canonicalTurnLock) {
        require(!storedCharacter(characterId).isNullOrBlank()) { "Personagem inexistente" }
        val next = runBlocking(Dispatchers.IO) { characters.list() }.firstOrNull { it.characterId != characterId }?.characterId
        val requestId = "delete-character-${UUID.randomUUID()}"
        val effects = JSONArray()
            .put(JSONObject().put("type", "player_state_set").put("path", "characters.${canonicalCharacterKey(characterId)}")
                .put("value", JSONObject().put("characterId", characterId).put("deleted", true)))
        if (activeCharacterId() == characterId) effects.put(JSONObject().put("type", "player_state_set").put("path", "activeCharacterId").put("value", next ?: JSONObject.NULL))
        canonicalTurn(JSONObject().put("text", "Excluir ficha canônica").put("request_id", requestId)
            .put("mechanical", true).put("input_channel", "GM_HELP").put("defer_narrative", true)
            .put("resolution", canonicalResolution(requestId, "character_state", "delete_character", "committed", JSONArray().put("barbara://cyberpunk-red/character/v1"), effects)))
        runBlocking(Dispatchers.IO) { characters.delete(characterId) }
        if (activeCharacterId() == characterId) prefs.edit().apply { if(next == null) remove("activeCharacterId") else putString("activeCharacterId", next) }.commit()
        JSONObject().put("ok", true).put("characterId", characterId)
    }

    fun loadCharacter(characterId: String?): String? {
        val id = characterId ?: activeCharacterId() ?: return null
        val raw = storedCharacter(id) ?: return null
        // The single VTT player token belongs to the active ficha only.
        if (id != activeCharacterId()) return raw
        return try {
            val c = JSONObject(raw)
            val snap = gateway.platformVttSnapshot(activeWorldId(), PLAYER_ACTOR_ID, "gm")
            val state = snap.getJSONObject("state")
            val map = state.optJSONObject("map") ?: JSONObject()
            val token = state.optJSONObject("tokens")?.optJSONObject(PLAYER_TOKEN_ID)
            if (token != null) {
                val prior = c.optJSONObject("worldPosition") ?: JSONObject()
                val sceneId = sceneIdFromMap(map)
                if (sceneId != null) {
                    val w = map.optDouble("width", 1.0).coerceAtLeast(1.0)
                    val h = map.optDouble("height", 1.0).coerceAtLeast(1.0)
                    val stateLocation = state.optString("location").takeIf { it.matches(Regex("[A-X]\\d+")) }
                    val rememberedPoi = prior.optString("poiCode").takeIf { it.matches(Regex("[A-X]\\d+")) }
                    prior.put("atlasId", "night-city-2045")
                        .put("mode", "interior")
                        .put("sceneId", sceneId)
                        .put("poiCode", stateLocation ?: rememberedPoi)
                        .put("local", JSONObject()
                            .put("x", (token.getDouble("x") / w).coerceIn(0.0, 1.0))
                            .put("y", (token.getDouble("y") / h).coerceIn(0.0, 1.0)))
                        .put("coreStateVersion", snap.getInt("state_version"))
                } else {
                    val savedX = prior.optDouble("x", Double.NaN)
                    val savedY = prior.optDouble("y", Double.NaN)
                    val keepGridCoords = !savedX.isNaN() && !savedY.isNaN() && (savedX > 1.0 || savedY > 1.0)
                    prior.put("atlasId", prior.optString("atlasId").ifBlank { "night-city-2045" })
                        .put("x", if (keepGridCoords) savedX else (token.getDouble("x") / MAP_WIDTH))
                        .put("y", if (keepGridCoords) savedY else (token.getDouble("y") / MAP_HEIGHT))
                        .put("mode", "street")
                        .put("coreStateVersion", snap.getInt("state_version"))
                    prior.remove("sceneId"); prior.remove("returnStreet"); prior.remove("local")
                }
                c.put("worldPosition", prior)
            }
            c.toString()
        } catch (_: Throwable) { raw }
    }

    // Spatial VTT and durable character revisions are distinct counters.
    private fun spatialConflict(characterId: String, expected: JSONObject? = null): JSONObject? {
        val raw = storedCharacter(characterId) ?: return JSONObject().put("ok", false).put("reason", "character_not_found")
        if (activeCharacterId() != characterId) return JSONObject().put("ok", false).put("blocked", true).put("reason", "ACTIVE_CHARACTER_CHANGED")
        val actual = JSONObject(raw).optLong("stateVersion", 0L)
        val requested = expected?.optLong("expectedCharacterStateVersion", -1L) ?: -1L
        if (requested >= 0L && requested != actual) return JSONObject().put("ok", false).put("blocked", true)
            .put("reason", "CAS_STATE_VERSION_CONFLICT").put("expectedStateVersion", requested).put("actualStateVersion", actual)
        return null
    }

    private fun spatialReceipt(characterId: String, character: JSONObject, coreVersion: Int, mode: String): JSONObject {
        val saved = saveCharacter(characterId, character.toString())
        if (!saved.optBoolean("ok", false)) return saved.put("coreStateChanged", true).put("coreStateVersion", coreVersion)
        return saved.put("mode", mode).put("coreStateVersion", coreVersion)
            .put("worldPosition", character.optJSONObject("worldPosition"))
    }

    /** Commit movement through Barbara VttAuthority; report success only after durable character save. */
    fun updatePosition(characterId: String, requested: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        spatialConflict(characterId, requested)?.let { return it }
        val raw = storedCharacter(characterId) ?: error("Personagem não encontrado")
        val rawX = requested.getDouble("x")
        val rawY = requested.getDouble("y")
        val isGridCoord = rawX > 1.0 || rawY > 1.0
        val nx = (if (isGridCoord) rawX / MAP_WIDTH else rawX).coerceIn(0.0, 1.0)
        val ny = (if (isGridCoord) rawY / MAP_HEIGHT else rawY).coerceIn(0.0, 1.0)
        var snap = gateway.platformVttSnapshot(activeWorldId(), PLAYER_ACTOR_ID, "gm")
        var version = snap.getInt("state_version")
        var state = snap.getJSONObject("state")
        val travelMode = requested.optString("travelMode", "walk").takeIf { it in setOf("walk", "vehicle") } ?: "walk"
        val vehicleId = "vehicle-player"
        if (travelMode == "vehicle" && !(state.optJSONObject("tokens") ?: JSONObject()).has(vehicleId)) {
            val spawned = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "gm", JSONObject()
                .put("command_id", "vehicle-spawn-${UUID.randomUUID()}")
                .put("base_version", version).put("command", "spawn_token")
                .put("tokenId", vehicleId).put("ownerId", PLAYER_ACTOR_ID).put("entityRef", "vehicle:player")
                .put("name", "Veículo do Edgerunner").put("x", nx * MAP_WIDTH).put("y", ny * MAP_HEIGHT).put("size", 1.6))
            version = spawned.getInt("state_version"); state = spawned.getJSONObject("state")
        }
        var out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "player", JSONObject()
            .put("command_id", "move-${UUID.randomUUID()}")
            .put("base_version", version)
            .put("command", "move_token")
            .put("tokenId", PLAYER_TOKEN_ID)
            .put("x", nx * MAP_WIDTH)
            .put("y", ny * MAP_HEIGHT))
        version = out.getInt("state_version"); state = out.getJSONObject("state")
        if (travelMode == "vehicle") {
            out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "player", JSONObject()
                .put("command_id", "vehicle-move-${UUID.randomUUID()}").put("base_version", version)
                .put("command", "move_token").put("tokenId", vehicleId)
                .put("x", nx * MAP_WIDTH).put("y", ny * MAP_HEIGHT))
            version = out.getInt("state_version"); state = out.getJSONObject("state")
        }
        val token = state.getJSONObject("tokens").getJSONObject(PLAYER_TOKEN_ID)
        var finalVersion = version
        val districtCode = requested.optString("districtCode").takeIf { it.matches(Regex("[A-X]")) }
        if (districtCode != null) {
            // Keep narrative/context location in the same transaction stream as the token position.
            val located = setAtlasMap(finalVersion, "district-$districtCode")
            finalVersion = located.getInt("state_version")
        }
        val canonical = JSONObject(requested.toString())
            .put("atlasId", requested.optString("atlasId").ifBlank { "night-city-2045" })
            .put("x", if (isGridCoord) rawX else (token.getDouble("x") / MAP_WIDTH))
            .put("y", if (isGridCoord) rawY else (token.getDouble("y") / MAP_HEIGHT))
            .put("normalizedX", token.getDouble("x") / MAP_WIDTH)
            .put("normalizedY", token.getDouble("y") / MAP_HEIGHT)
            .put("mode", "street")
            .put("travelMode", travelMode)
            .put("coreStateVersion", finalVersion)
        canonical.remove("expectedCharacterStateVersion")
        val character = JSONObject(raw).put("worldPosition", canonical)
        return spatialReceipt(characterId, character, finalVersion, "barbara-vtt-authority")
    }

    fun enterScene(characterId: String, requested: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        spatialConflict(characterId, requested)?.let { return it }
        val raw = storedCharacter(characterId) ?: error("Personagem não encontrado")
        val character = JSONObject(raw)
        val sceneId = requested.getString("sceneId")
        val poiCode = requested.optString("poiCode").takeIf { it.matches(Regex("[A-X]\\d+")) }
        val scene = findScene(sceneId)
        val width = scene.getDouble("width")
        val height = scene.getDouble("height")
        val gridPx = scene.optInt("gridPx", 100).coerceAtLeast(1)
        val entry = scene.optJSONObject("entry") ?: JSONObject().put("x", 0.5).put("y", 0.9)
        val ex = entry.optDouble("x", 0.5).coerceIn(0.0, 1.0)
        val ey = entry.optDouble("y", 0.9).coerceIn(0.0, 1.0)

        val prior = character.optJSONObject("worldPosition") ?: JSONObject()
        val returnStreet = if (prior.optString("mode") == "interior")
            JSONObject((prior.optJSONObject("returnStreet") ?: prior).toString())
        else JSONObject(prior.toString())
        returnStreet.put("atlasId", "night-city-2045").put("mode", "street")
        returnStreet.remove("sceneId"); returnStreet.remove("poiCode"); returnStreet.remove("returnStreet"); returnStreet.remove("local")

        var snap = gateway.platformVttSnapshot(activeWorldId(), PLAYER_ACTOR_ID, "gm")
        var version = snap.getInt("state_version")
        var out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "gm", JSONObject()
            .put("command_id", "scene-grid-${UUID.randomUUID()}")
            .put("base_version", version)
            .put("command", "set_grid")
            .put("grid", JSONObject()
                .put("type", "square").put("size", gridPx).put("scale", 1.0).put("unit", "scene-px")
                .put("originX", 0).put("originY", 0).put("orientation", "flat")))
        version = out.getInt("state_version")

        val tile = JSONObject().put("id", sceneId).put("src", scene.getString("src"))
            .put("x", 0).put("y", 0).put("w", width).put("h", height).put("z", 0)
        val map = JSONObject().put("tiles", JSONArray().put(tile)).put("width", width).put("height", height)
            .put("atlas_namespace", if (poiCode != null) "cyberpunk-red/night-city-2045" else "cyberpunk-red/tactical-scene")
            .put("occluders", JSONArray())
        if (poiCode != null) map.put("location_id", poiCode)
        out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "gm", JSONObject()
            .put("command_id", "scene-map-${UUID.randomUUID()}")
            .put("base_version", version).put("command", "set_map").put("map", map))
        version = out.getInt("state_version")
        out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "player", JSONObject()
            .put("command_id", "scene-enter-${UUID.randomUUID()}")
            .put("base_version", version).put("command", "move_token").put("tokenId", PLAYER_TOKEN_ID)
            .put("x", ex * width).put("y", ey * height))
        version = out.getInt("state_version")
        val token = out.getJSONObject("state").getJSONObject("tokens").getJSONObject(PLAYER_TOKEN_ID)

        val canonical = JSONObject(returnStreet.toString())
            .put("mode", "interior").put("sceneId", sceneId).put("poiCode", poiCode)
            .put("returnStreet", returnStreet)
            .put("local", JSONObject().put("x", token.getDouble("x") / width).put("y", token.getDouble("y") / height))
            .put("coreStateVersion", version)
        character.put("worldPosition", canonical)
        return spatialReceipt(characterId, character, version, "barbara-vtt-scene")
    }

    fun updateScenePosition(characterId: String, requested: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        spatialConflict(characterId, requested)?.let { return it }
        val raw = storedCharacter(characterId) ?: error("Personagem não encontrado")
        val character = JSONObject(raw)
        val sceneId = requested.getString("sceneId")
        val scene = findScene(sceneId)
        val width = scene.getDouble("width"); val height = scene.getDouble("height")
        val nx = requested.getDouble("x").coerceIn(0.0, 1.0); val ny = requested.getDouble("y").coerceIn(0.0, 1.0)
        val snap = gateway.platformVttSnapshot(activeWorldId(), PLAYER_ACTOR_ID, "gm")
        val map = snap.getJSONObject("state").optJSONObject("map") ?: error("Mapa VTT ausente")
        require(sceneIdFromMap(map) == sceneId) { "Cena VTT divergente" }
        val out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "player", JSONObject()
            .put("command_id", "scene-move-${UUID.randomUUID()}").put("base_version", snap.getInt("state_version"))
            .put("command", "move_token").put("tokenId", PLAYER_TOKEN_ID).put("x", nx * width).put("y", ny * height))
        val token = out.getJSONObject("state").getJSONObject("tokens").getJSONObject(PLAYER_TOKEN_ID)
        val canonical = character.optJSONObject("worldPosition") ?: JSONObject()
        canonical.put("mode", "interior").put("sceneId", sceneId)
            .put("local", JSONObject().put("x", token.getDouble("x") / width).put("y", token.getDouble("y") / height))
            .put("coreStateVersion", out.getInt("state_version"))
        character.put("worldPosition", canonical)
        return spatialReceipt(characterId, character, out.getInt("state_version"), "barbara-vtt-scene")
    }

    fun exitScene(characterId: String): JSONObject = synchronized(canonicalTurnLock) {
        spatialConflict(characterId)?.let { return it }
        val raw = storedCharacter(characterId) ?: error("Personagem não encontrado")
        val character = JSONObject(raw)
        val prior = character.optJSONObject("worldPosition") ?: JSONObject()
        val returnStreet = JSONObject((prior.optJSONObject("returnStreet") ?: prior).toString())
        val nx = returnStreet.optDouble("x", 0.602).coerceIn(0.0, 1.0)
        val ny = returnStreet.optDouble("y", 0.487).coerceIn(0.0, 1.0)
        val districtCode = returnStreet.optString("districtCode").takeIf { it.matches(Regex("[A-X]")) }

        var snap = gateway.platformVttSnapshot(activeWorldId(), PLAYER_ACTOR_ID, "gm")
        var version = snap.getInt("state_version")
        var out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "gm", JSONObject()
            .put("command_id", "atlas-grid-${UUID.randomUUID()}").put("base_version", version).put("command", "set_grid")
            .put("grid", JSONObject().put("type", "square").put("size", 30).put("scale", 1.0).put("unit", "atlas-cell")
                .put("originX", 0).put("originY", 0).put("orientation", "flat")))
        version = out.getInt("state_version")
        out = setAtlasMap(version, districtCode?.let { "district-$it" })
        version = out.getInt("state_version")
        out = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "player", JSONObject()
            .put("command_id", "scene-exit-${UUID.randomUUID()}").put("base_version", version).put("command", "move_token")
            .put("tokenId", PLAYER_TOKEN_ID).put("x", nx * MAP_WIDTH).put("y", ny * MAP_HEIGHT))
        version = out.getInt("state_version")
        val token = out.getJSONObject("state").getJSONObject("tokens").getJSONObject(PLAYER_TOKEN_ID)
        val canonical = JSONObject(returnStreet.toString()).put("atlasId", "night-city-2045")
            .put("x", token.getDouble("x") / MAP_WIDTH).put("y", token.getDouble("y") / MAP_HEIGHT)
            .put("mode", "street").put("coreStateVersion", version)
        canonical.remove("sceneId"); canonical.remove("poiCode"); canonical.remove("returnStreet"); canonical.remove("local")
        character.put("worldPosition", canonical)
        return spatialReceipt(characterId, character, version, "barbara-vtt-authority")
    }

    fun ensureSceneNpcs(characterId: String, requested: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        spatialConflict(characterId, requested)?.let { return it }
        val rawCharacter = storedCharacter(characterId) ?: error("Personagem não encontrado")
        val character = JSONObject(rawCharacter)
        val campaign = campaignStateOf(character)
        val registry = enemyVisualRegistry(campaign)
        val (consumedArray, consumed) = consumedEnemyVisualIds(campaign)
        val combatStore = campaign.optJSONObject("npcCombat") ?: JSONObject().also { campaign.put("npcCombat", it) }

        val sceneId = requested.getString("sceneId")
        val poiCode = requested.optString("poiCode").takeIf { it.matches(Regex("[A-X]\\d+")) }
        val count = requested.optInt("count", 3).coerceIn(0, 8)
        val danger = requested.optInt("danger", 1).coerceIn(0, 3)
        val points = requested.optJSONArray("spawnPoints") ?: JSONArray()
        val requestedProfiles = requested.optJSONArray("npcProfiles") ?: JSONArray()
        var snap = gateway.platformVttSnapshot(activeWorldId(), PLAYER_ACTOR_ID, "gm")
        var version = snap.getInt("state_version")
        var state = snap.getJSONObject("state")
        val map = state.optJSONObject("map") ?: error("Mapa VTT ausente")
        require(sceneIdFromMap(map) == sceneId) { "Cena VTT divergente para NPCs" }
        val width = map.optDouble("width", 1.0).coerceAtLeast(1.0)
        val height = map.optDouble("height", 1.0).coerceAtLeast(1.0)
        val key = poiCode ?: sceneId
        val femaleFirst = listOf("Mara","Rin","Nix","Tess","Sable","Miko","Iris","Avery","Lena","Juno","Vera","Noa")
        val maleFirst = listOf("Jax","Kiro","Vale","Gage","Dax","Niko","Rafe","Tomas","Malik","Kenji","Arun","Mateo")
        val last = listOf("Kane","Voss","Ortiz","Cho","Mendez","Rhyne","Vale","Kovac","Sato","Dunne","Cross","Reyes","Okafor","Singh","Navarro","Haddad")
        val roster = JSONArray()
        val dead = JSONArray()

        for (i in 0 until count) {
            val requestProfile = if (i < requestedProfiles.length()) requestedProfiles.optJSONObject(i) else null
            val defaultTokenId = "npc-${key.lowercase()}-${i + 1}"
            val externalEnemyId = requestProfile?.optString("enemyId")?.takeIf { it.isNotBlank() }
            val enemyId = externalEnemyId ?: defaultTokenId
            val safeExternal = externalEnemyId?.lowercase()?.replace(Regex("[^a-z0-9._-]+"), "-")?.trim('-')?.take(54)
            val tokenId = requestProfile?.optString("tokenId")?.takeIf { it.matches(Regex("[a-zA-Z0-9._-]{1,64}")) }
                ?: if (!safeExternal.isNullOrBlank()) "npc-$safeExternal" else defaultTokenId
            val seed = (enemyId + ":" + key + ":" + i).hashCode() and Int.MAX_VALUE
            val profile = registry.optJSONObject(enemyId)?.let {
                JSONObject().put("sex", it.optString("sex")).put("ageGroup", it.optString("ageGroup"))
                    .put("appearanceGroup", it.optString("appearanceGroup", it.optString("race")))
            } ?: demographicProfile(seed, requestProfile)
            val visual = allocateEnemyVisual(enemyId, profile, registry, consumedArray, consumed)
            val sex = visual.getString("sex")
            val generatedName = (if (sex == "female") femaleFirst else maleFirst)[seed % 12] + " " + last[(seed / 7) % last.size]
            val name = visual.optString("name").takeIf { it.isNotBlank() }
                ?: requestProfile?.optString("name")?.takeIf { it.isNotBlank() }
                ?: generatedName
            visual.put("name", name).put("lastSeenAt", System.currentTimeMillis())
            requestProfile?.optString("faction")?.takeIf { it.isNotBlank() }?.let { visual.put("faction", it) }
            requestProfile?.optString("role")?.takeIf { it.isNotBlank() }?.let { visual.put("role", it) }

            // hp<=0 is canonical campaign evidence that this enemy died. Its portrait remains consumed forever.
            val combat = combatStore.optJSONObject(enemyId) ?: combatStore.optJSONObject(tokenId)
            val isDead = visual.optString("status") == "dead" || (combat != null && combat.optDouble("hp", 1.0) <= 0.0)
            if (isDead) {
                visual.put("status", "dead").put("diedAt", visual.optLong("diedAt", System.currentTimeMillis()))
                dead.put(JSONObject(visual.toString()).put("enemyId", enemyId).put("tokenId", tokenId))
                continue
            }
            visual.put("status", "alive")

            var tokens = state.optJSONObject("tokens") ?: JSONObject()
            if (!tokens.has(tokenId)) {
                val point = if (i < points.length()) points.optJSONObject(i) else null
                val nx = point?.optDouble("x", 0.25 + (i * 0.17) % 0.55) ?: (0.25 + (i * 0.17) % 0.55)
                val ny = point?.optDouble("y", 0.28 + (i * 0.13) % 0.45) ?: (0.28 + (i * 0.13) % 0.45)
                val spawned = gateway.platformVttCommand(activeWorldId(), PLAYER_ACTOR_ID, "gm", JSONObject()
                    .put("command_id", "npc-spawn-${UUID.randomUUID()}").put("base_version", version)
                    .put("command", "spawn_token").put("tokenId", tokenId).put("ownerId", "gm")
                    .put("entityRef", "npc:$enemyId").put("name", name)
                    .put("x", nx.coerceIn(0.05,0.95) * width).put("y", ny.coerceIn(0.05,0.95) * height).put("size", 1.0))
                version = spawned.getInt("state_version"); state = spawned.getJSONObject("state"); tokens = state.getJSONObject("tokens")
            }
            val t = tokens.getJSONObject(tokenId)
            // Core v1.25 pp.412-413: use canonical Mook stat blocks, never pseudo-random combat stats.
            val abbreviatedProfile = requestProfile?.optBoolean("abbreviatedStats", false) == true
            val gangGuideProfile = requestProfile?.optBoolean("gangGuideStats", false) == true
            val canonicalProfile = requestProfile?.optBoolean("canonicalStats", false) == true
            val requestedMook = requestProfile?.optString("mookType")?.lowercase()?.replace(Regex("[^a-z]"), "")
            val mookType = when {
                gangGuideProfile -> "gangguide"
                abbreviatedProfile -> "everyday"
                canonicalProfile -> "dangergal"
                requestedMook in setOf("bodyguard", "boosterganger", "roadganger", "securityoperative", "securityofficer") -> requestedMook!!
                danger >= 3 -> if (i % 2 == 0) "securityoperative" else "bodyguard"
                danger == 2 -> listOf("securityoperative", "bodyguard", "roadganger")[i % 3]
                else -> listOf("boosterganger", "roadganger", "bodyguard", "securityoperative")[i % 4]
            }
            val mook = when (mookType) {
                // Everyday People v1.01 uses deliberately abbreviated stat blocks. Unknown full STAT values are not fabricated.
                "everyday" -> JSONObject().put("ref",0).put("dex",0).put("tech",0).put("will",0).put("body",0).put("move",0).put("maxHp",20).put("sp",0).put("evasion",0).put("concentration",0).put("resistTortureDrugsBase",0).put("cybertechBase",0).put("weaponId","brawling").put("weaponSkill",0).put("combatNumber",0).put("initiativeBase",0).put("evasionBase",0)
                // Night City Gang Guide v1.0 supplies abbreviated combat blocks, including an explicit Death Save, COM # and INIT.
                // Unknown full STATs stay zero; the source's complete BASE values are used directly where supplied.
                "gangguide" -> JSONObject().put("ref",0).put("dex",0).put("tech",0).put("will",0).put("body",0).put("move",0).put("maxHp",20).put("deathSave",0).put("sp",0).put("spHead",0).put("spBody",0).put("evasion",0).put("concentration",0).put("resistTortureDrugsBase",0).put("cybertechBase",0).put("weaponId","brawling").put("weaponSkill",0).put("combatNumber",0).put("initiativeBase",0).put("evasionBase",0)
                "bodyguard" -> JSONObject().put("ref",6).put("dex",5).put("tech",2).put("will",4).put("body",6).put("move",4).put("maxHp",35).put("sp",7).put("evasion",2).put("concentration",2).put("resistTortureDrugsBase",8).put("cybertechBase",2).put("weaponId","shotgun").put("weaponSkill",4)
                "roadganger" -> JSONObject().put("ref",6).put("dex",4).put("tech",4).put("will",3).put("body",3).put("move",3).put("maxHp",25).put("sp",7).put("evasion",2).put("concentration",2).put("resistTortureDrugsBase",3).put("cybertechBase",4).put("weaponId","bow").put("weaponSkill",4)
                "securityoperative" -> JSONObject().put("ref",7).put("dex",4).put("tech",2).put("will",3).put("body",5).put("move",3).put("maxHp",30).put("sp",7).put("evasion",2).put("concentration",4).put("resistTortureDrugsBase",5).put("cybertechBase",2).put("weaponId","assaultRifle").put("weaponSkill",3)
                // Core v1.25 p.415 + Errata v1.25 p.4: Security Officer has M Armorjack SP12, Stealth 8 (6), Tactics 6.
                "securityofficer" -> JSONObject().put("ref",6).put("refBase",8).put("dex",4).put("dexBase",6).put("tech",4).put("will",5).put("body",7).put("move",4).put("moveBase",6).put("maxHp",40).put("deathSave",7).put("sp",12).put("spHead",12).put("spBody",12).put("evasion",8).put("concentration",7).put("stealth",6).put("stealthBase",8).put("tactics",6).put("resistTortureDrugsBase",10).put("cybertechBase",4).put("weaponId","assaultRifle").put("weaponSkill",8)
                else -> JSONObject().put("ref",6).put("dex",5).put("tech",2).put("will",2).put("body",2).put("move",4).put("maxHp",20).put("deathSave",2).put("sp",4).put("evasion",2).put("concentration",2).put("resistTortureDrugsBase",4).put("cybertechBase",2).put("weaponId","veryHeavyPistol").put("weaponSkill",6)
            }
            if (gangGuideProfile && requestProfile != null) {
                val bounded = mapOf(
                    "maxHp" to (1..200), "deathSave" to (1..20), "move" to (0..20), "cool" to (0..20),
                    "sp" to (0..30), "spHead" to (0..30), "spBody" to (0..30), "weaponSkill" to (0..30),
                    "combatNumber" to (0..30), "initiativeBase" to (0..30), "evasionBase" to (0..30)
                )
                for ((field, range) in bounded) if (requestProfile.has(field)) {
                    val value = requestProfile.optInt(field, mook.optInt(field, range.first)).coerceIn(range.first, range.last)
                    mook.put(field, value)
                }
                requestProfile.optString("weaponId").takeIf { it.matches(Regex("[a-zA-Z0-9._:-]{1,96}")) }?.let { mook.put("weaponId", it) }
                requestProfile.optJSONObject("weaponProfile")?.let { wp ->
                    val type = wp.optString("type").takeIf { it in setOf("pistol","smg","shotgun","assaultRifle","sniperRifle","bow","grenadeLauncher","rocketLauncher","melee") } ?: "pistol"
                    val rawDamage = wp.optInt("damageDice", 0)
                    val rawRof = wp.optInt("rof", 0)
                    require(rawDamage in 1..8 && rawRof in 1..2) { "Ataque Gang Guide sem runtime numérico" }
                    val damage = rawDamage
                    val rof = rawRof
                    mook.put("weaponProfile", JSONObject().put("label", wp.optString("label", "Gang Guide weapon").take(100)).put("type", type)
                        .put("damageDice", damage).put("rof", rof).put("source", wp.optString("source", "Night City Gang Guide v1.0").take(120)))
                }
            }
            if (canonicalProfile && requestProfile != null) {
                // Danger Gal Dossier profiles are authoritative stat blocks supplied by the catalog.
                // Only bounded scalar combat fields are accepted; generic scene generation keeps the Core mook defaults above.
                val bounded = mapOf(
                    "ref" to (0..20), "dex" to (0..20), "tech" to (0..20), "will" to (0..20), "body" to (0..20), "move" to (0..20),
                    "int" to (0..20), "cool" to (0..20), "emp" to (0..20), "maxHp" to (1..200), "deathSave" to (0..20),
                    "sp" to (0..30), "spHead" to (0..30), "spBody" to (0..30), "evasion" to (0..30), "concentration" to (0..30),
                    "resistTortureDrugsBase" to (0..30), "cybertechBase" to (0..30), "weaponSkill" to (0..30), "stealth" to (0..30), "tactics" to (0..30),
                    "combatNumber" to (0..30), "initiativeBase" to (0..20), "evasionBase" to (0..30)
                )
                for ((field, range) in bounded) if (requestProfile.has(field)) {
                    val value = requestProfile.optInt(field, mook.optInt(field, range.first)).coerceIn(range.first, range.last)
                    mook.put(field, value)
                }
                requestProfile.optString("weaponId").takeIf { it.matches(Regex("[a-zA-Z0-9._:-]{1,96}")) }?.let { mook.put("weaponId", it) }
                requestProfile.optJSONObject("weaponProfile")?.let { wp ->
                    val type = wp.optString("type").takeIf { it in setOf("pistol","smg","shotgun","assaultRifle","sniperRifle","bow","grenadeLauncher","rocketLauncher","melee") } ?: "pistol"
                    val safe = JSONObject().put("label", wp.optString("label", "Danger Gal weapon").take(100)).put("type", type)
                        .put("damageDice", wp.optInt("damageDice", 2).coerceIn(0, 8)).put("rof", wp.optInt("rof", 1).coerceIn(1, 2))
                        .put("source", wp.optString("source", "Danger Gal Dossier").take(120))
                    mook.put("weaponProfile", safe)
                }
            }
            val ref=mook.getInt("ref");val dex=mook.getInt("dex");val will=mook.getInt("will");val body=mook.getInt("body")
            val evasion=mook.getInt("evasion");val concentration=mook.getInt("concentration");val maxHp=mook.getInt("maxHp")
            val weaponId=mook.getString("weaponId");val weaponSkill=mook.getInt("weaponSkill");val move=mook.getInt("move");val sp=mook.getInt("sp")
            roster.put(JSONObject()
                .put("enemyId", enemyId).put("tokenId", tokenId).put("name", name)
                .put("visualId", visual.getString("visualId")).put("tokenSrc", visual.getString("tokenSrc"))
                .put("sex", visual.getString("sex")).put("sexLabel", visual.optString("sexLabel"))
                .put("ageGroup", visual.getString("ageGroup")).put("ageLabel", visual.optString("ageLabel"))
                .put("ageRange", visual.optString("ageRange"))
                .put("race", visual.getString("race")).put("appearanceGroup", visual.getString("appearanceGroup"))
                .put("appearanceLabel", visual.optString("appearanceLabel"))
                .put("faction", visual.optString("faction", requestProfile?.optString("faction") ?: ""))
                .put("x", t.getDouble("x") / width).put("y", t.getDouble("y") / height)
                .put("hp", combat?.optInt("hp", maxHp) ?: maxHp).put("maxHp", combat?.optInt("maxHp", maxHp) ?: maxHp)
                .put("sp", combat?.optInt("sp", sp) ?: sp)
                .put("ref", ref).put("dex", dex).put("tech", mook.getInt("tech")).put("evasion", evasion).put("will", will).put("concentration", concentration).put("body", body)
                .put("resistTortureDrugsBase", mook.getInt("resistTortureDrugsBase")).put("cybertechBase", mook.getInt("cybertechBase")).put("mookType", mookType)
                .put("weaponId", weaponId).put("weaponSkill", weaponSkill).put("move", move)
                .put("refBase", mook.optInt("refBase", ref)).put("dexBase", mook.optInt("dexBase", dex)).put("moveBase", mook.optInt("moveBase", move))
                .put("spHead", mook.optInt("spHead", sp)).put("spBody", mook.optInt("spBody", sp)).put("deathSave", mook.optInt("deathSave", body))
                .put("stealth", mook.optInt("stealth", 0)).put("stealthBase", mook.optInt("stealthBase", mook.optInt("stealth", 0))).put("tactics", mook.optInt("tactics", 0))
                .put("int", mook.optInt("int", 0)).put("cool", mook.optInt("cool", 0)).put("emp", mook.optInt("emp", 0))
                .put("level", requestProfile?.optString("level") ?: "").put("role", requestProfile?.optString("role") ?: visual.optString("role", ""))
                .put("sourceKey", requestProfile?.optString("sourceKey") ?: "").put("bookPage", requestProfile?.opt("bookPage"))
                .put("weaponProfile", mook.optJSONObject("weaponProfile"))
                .put("canonicalStats", canonicalProfile)
                .put("abbreviatedStats", abbreviatedProfile)
                .put("gangGuideStats", gangGuideProfile)
                .put("combatNumber", mook.optInt("combatNumber", requestProfile?.optInt("combatNumber", 0) ?: 0))
                .put("initiativeBase", mook.optInt("initiativeBase", requestProfile?.optInt("initiativeBase", ref) ?: ref))
                .put("evasionBase", mook.optInt("evasionBase", requestProfile?.optInt("evasionBase", evasion) ?: evasion))
                .put("archetype", requestProfile?.optString("archetype") ?: "")
                .put("importantSkills", requestProfile?.optJSONArray("importantSkills") ?: JSONArray())
                .put("disposition", requestProfile?.optString("disposition")?.takeIf { it in setOf("friendly", "neutral", "hostile") } ?: if (danger >= 2) "hostile" else "neutral")
                .put("status", "alive"))
        }
        val saved = spatialReceipt(characterId, character, version, "barbara-vtt-npcs")
        if (!saved.optBoolean("ok", false)) return saved
        return saved.put("sceneId", sceneId).put("poiCode", poiCode)
            .put("campaignPatch", JSONObject().put("enemyVisualRegistry", registry).put("consumedEnemyVisualIds", consumedArray).put("npcCombat", combatStore))
            .put("npcs", roster).put("deadNpcs", dead)
            .put("visualRegistryCount", registry.length()).put("consumedVisualCount", consumed.size)
    }

    fun moveSceneNpc(requested: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        val sceneId = requested.getString("sceneId")
        val tokenId = requested.getString("tokenId")
        val nx = requested.getDouble("x").coerceIn(0.0, 1.0)
        val ny = requested.getDouble("y").coerceIn(0.0, 1.0)
        val snap = gateway.platformVttSnapshot(activeWorldId(), PLAYER_ACTOR_ID, "gm")
        val state = snap.getJSONObject("state")
        val map = state.optJSONObject("map") ?: error("Mapa VTT ausente")
        require(sceneIdFromMap(map) == sceneId) { "Cena VTT divergente para NPC" }
        require((state.optJSONObject("tokens") ?: JSONObject()).has(tokenId)) { "NPC inexistente" }
        val width = map.optDouble("width", 1.0).coerceAtLeast(1.0)
        val height = map.optDouble("height", 1.0).coerceAtLeast(1.0)
        val out = gateway.platformVttCommand(activeWorldId(), "gm", "gm", JSONObject()
            .put("command_id", "npc-move-${UUID.randomUUID()}").put("base_version", snap.getInt("state_version"))
            .put("command", "move_token").put("tokenId", tokenId).put("x", nx * width).put("y", ny * height))
        val token = out.getJSONObject("state").getJSONObject("tokens").getJSONObject(tokenId)
        return JSONObject().put("ok", true).put("tokenId", tokenId)
            .put("x", token.getDouble("x") / width).put("y", token.getDouble("y") / height)
            .put("stateVersion", out.getInt("state_version"))
    }

    fun vttSnapshot(): JSONObject = gateway.platformVttSnapshot(activeWorldId(), PLAYER_ACTOR_ID, "gm")

    fun bindToken(payload: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        val characterId = payload.getString("entityId")
        // Read the durable row, not the scene projection for the active token.
        val raw = storedCharacter(characterId) ?: return JSONObject().put("ok", false).put("reason", "character_not_found")
        val character = JSONObject(raw)
        val actualVersion = character.optLong("stateVersion", 0L)
        val expectedVersion = payload.optLong("stateVersion", -1L)
        if (expectedVersion >= 0L && actualVersion > 0L && expectedVersion != actualVersion) {
            return JSONObject().put("ok", false).put("resolved", false).put("blocked", true)
                .put("reason", "CAS_STATE_VERSION_CONFLICT")
                .put("expectedStateVersion", expectedVersion).put("actualStateVersion", actualVersion)
        }
        val assets = character.optJSONObject("assets") ?: JSONObject()
        var changed = false
        for (field in listOf("portraitDataUrl", "tokenDataUrl")) {
            if (payload.has(field) && (!assets.has(field) || assets.opt(field) != payload.opt(field))) {
                assets.put(field, payload.opt(field))
                changed = true
            }
        }
        // Normal Save already persisted these exact assets. Do not advance the
        // revision a second time for an identical binding.
        if (!changed) {
            return JSONObject().put("ok", true).put("resolved", true)
                .put("mode", "barbara-vtt-binding").put("entityId", characterId)
                .put("stateVersion", actualVersion).put("changed", false)
        }
        character.put("assets", assets)
        val saved = saveCharacter(characterId, character.toString())
        if (!saved.optBoolean("ok", false)) return saved
        return saved.put("mode", "barbara-vtt-binding").put("entityId", characterId).put("changed", true)
    }

    fun snapshot(label: String): JSONObject {
        return createWorldBackup(label)
    }

    // --- RUN13 Durable Wallet, Reward Eligibility, World Time Verification & Rule Resolver ---

    private val walletPrefs by lazy {
        context.getSharedPreferences("cpred-wallet-ledger-v1", Context.MODE_PRIVATE)
    }

    // The authoritative economic receipt is stored in the SAME Room character row as eurobucks.
    // The old SharedPreferences ledger is read-only for compatibility with previously paid saves.
    private fun jacketPlanAndProvenance(
        c: JSONObject, rewardId: String, crewSize: Int, itemIds: JSONArray, amount: Int
    ): String? {
        if (crewSize !in 1..30 || amount <= 0) return "INVALID_CREW_OR_AMOUNT"
        val allowed = setOf("FALCO_ITEMS", "FALCO_ADVANCE", "FALCO_FULL_SET_BONUS", "ARASAKA_BIOMONITOR")
        if (rewardId !in allowed) return "UNKNOWN_REWARD_SOURCE"
        val unique = mutableSetOf<String>()
        for (i in 0 until itemIds.length()) {
            val id = itemIds.optString(i)
            if (id.isBlank() || !unique.add(id)) return "INVALID_RECOVERED_ITEM_IDS"
        }
        if (rewardId != "FALCO_ITEMS" && itemIds.length() != 0) return "UNEXPECTED_REWARD_ITEMS"
        if (rewardId == "FALCO_ITEMS" && itemIds.length() == 0) return "RECOVERED_ITEMS_REQUIRED"
        val expected = when (rewardId) {
            "FALCO_ITEMS" -> 500L * crewSize * itemIds.length()
            "FALCO_ADVANCE" -> 500L * crewSize
            "FALCO_FULL_SET_BONUS" -> 1000L
            else -> 5000L
        }
        if (expected != amount.toLong()) return "REWARD_PLAN_MISMATCH"
        val jacket = c.optJSONObject("campaignState")?.optJSONObject("theJacketCampaign")
            ?: return "THE_JACKET_CAMPAIGN_NOT_STARTED"
        val story = jacket.optJSONObject("story") ?: return "JACKET_STORY_PROVENANCE_MISSING"
        val completed = story.optJSONArray("completed") ?: JSONArray()
        val history = story.optJSONArray("history") ?: JSONArray()
        val finished = (0 until completed.length()).map { completed.optString(it) }.toSet()
        val current = story.optString("current")
        val completedPings = story.optJSONArray("completedPings") ?: JSONArray()
        if (rewardId == "FALCO_ADVANCE" && "meeting_falco" !in finished &&
            current != "meeting_falco") return "FALCO_MEETING_NOT_REACHED"
        if (rewardId == "FALCO_FULL_SET_BONUS" && completedPings.length() != 3)
            return "FALCO_FULL_SET_NOT_RECOVERED"
        if (rewardId == "FALCO_ITEMS") {
            val recordedItems = mutableSetOf<String>()
            for (i in 0 until history.length()) {
                val event = history.optJSONObject(i) ?: continue
                if (event.optString("type") in setOf("item_recovered", "recovered_item"))
                    recordedItems.add(event.optString("itemId"))
            }
            for (i in 0 until itemIds.length()) {
                if (itemIds.optString(i) !in recordedItems) return "REWARD_ITEM_NOT_RECORDED_RECOVERED"
            }
        }
        if (rewardId == "ARASAKA_BIOMONITOR" &&
            (0 until history.length()).none { i ->
                history.optJSONObject(i)?.optString("type") == "arasaka_biomonitor_sold"
            }) return "BIOMONITOR_SALE_NOT_AUTHORIZED"
        return null
    }

    fun walletGetTransaction(payload: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        val key = payload.optString("idempotencyKey").trim()
        val txId = payload.optString("transactionId").trim()
        val lookup = key.ifEmpty { txId }
        if (lookup.isEmpty()) return JSONObject().put("ok", false).put("found", false)
            .put("reason", "MISSING_TRANSACTION_KEY")
        val charId = payload.optString("characterId").ifBlank { activeCharacterId().orEmpty() }
        if (charId.isNotEmpty()) {
            val c = storedCharacter(charId)?.let { JSONObject(it) }
            val receipts = c?.optJSONObject("campaignState")?.optJSONObject("walletReceiptsV3")
            if (receipts != null) {
                val byKey = receipts.optJSONObject(lookup)
                val byTx = if (byKey == null) (0 until receipts.length()).mapNotNull { i ->
                    val name = receipts.names()?.optString(i) ?: return@mapNotNull null
                    receipts.optJSONObject(name)
                }.firstOrNull { it.optString("transactionId") == txId && txId.isNotBlank() } else null
                val receipt = byKey ?: byTx
                if (receipt != null) return JSONObject(receipt.toString()).put("found", true)
            }
        }
        // Legacy saved receipts prevent accidental re-crediting an old rewarded mission.
        val legacy = walletPrefs.getString("tx:$lookup", null)
            ?: return JSONObject().put("ok", true).put("found", false)
        return JSONObject(legacy).put("found", true)
    }

    data class DiceEvaluation(
        val formula: String,
        val count: Int,
        val sides: Int,
        val modifier: Int,
        val rolls: List<Int>,
        val total: Int,
        val sixesCount: Int,
        val isCriticalInjuryTrigger: Boolean,
        val naturalD10: Int?,
        val extraD10: Int?,
        val isD10Explosion: Boolean,
        val isD10Botch: Boolean
    )

    private fun evaluateDiceExpression(formulaRaw: String): DiceEvaluation {
        val formula = formulaRaw.trim().lowercase().replace(" ", "")
        val match = Regex("""^(\d*)d(\d+)([+-]\d+)?$""").find(formula)
        if (match != null) {
            val count = match.groupValues[1].let { if (it.isEmpty()) 1 else it.toInt() }.coerceIn(1, 100)
            val sides = match.groupValues[2].toInt().coerceIn(2, 100)
            val mod = match.groupValues[3].let { if (it.isEmpty()) 0 else it.toInt() }

            if (sides == 10 && count == 1) {
                val nat = kotlin.random.Random.nextInt(1, 11)
                var extra = 0
                var exploded = false
                var botched = false
                if (nat == 10) {
                    extra = kotlin.random.Random.nextInt(1, 11)
                    exploded = true
                } else if (nat == 1) {
                    extra = kotlin.random.Random.nextInt(1, 11)
                    botched = true
                }
                val total = when {
                    exploded -> 10 + extra + mod
                    botched -> 1 - extra + mod
                    else -> nat + mod
                }
                return DiceEvaluation(
                    formula = formulaRaw,
                    count = 1,
                    sides = 10,
                    modifier = mod,
                    rolls = if (extra > 0) listOf(nat, extra) else listOf(nat),
                    total = total,
                    sixesCount = 0,
                    isCriticalInjuryTrigger = false,
                    naturalD10 = nat,
                    extraD10 = if (extra > 0) extra else null,
                    isD10Explosion = exploded,
                    isD10Botch = botched
                )
            } else {
                val rolls = mutableListOf<Int>()
                var sixes = 0
                var sum = 0
                repeat(count) {
                    val r = kotlin.random.Random.nextInt(1, sides + 1)
                    rolls.add(r)
                    sum += r
                    if (sides == 6 && r == 6) sixes++
                }
                val total = sum + mod
                return DiceEvaluation(
                    formula = formulaRaw,
                    count = count,
                    sides = sides,
                    modifier = mod,
                    rolls = rolls,
                    total = total,
                    sixesCount = sixes,
                    isCriticalInjuryTrigger = (sides == 6 && sixes >= 2),
                    naturalD10 = null,
                    extraD10 = null,
                    isD10Explosion = false,
                    isD10Botch = false
                )
            }
        }
        val intVal = formula.toIntOrNull()
        if (intVal != null) {
            return DiceEvaluation(formulaRaw, 1, 1, 0, listOf(intVal), intVal, 0, false, null, null, false, false)
        }
        val d10Obj = rollCriticalD10()
        val nat = d10Obj.getInt("natural")
        val ext = d10Obj.optInt("extra")
        return DiceEvaluation(formulaRaw, 1, 10, 0, if (ext > 0) listOf(nat, ext) else listOf(nat), d10Obj.getInt("total"), 0, false, nat, ext, nat == 10, nat == 1)
    }

    fun walletCreditMissionReward(payload: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        val deny = { reason: String -> JSONObject().put("ok", false).put("resolved", false)
            .put("blocked", true).put("reason", reason) }
        val accountId = payload.optString("accountId").trim()
        val campaignId = payload.optString("campaignId").trim()
        val key = payload.optString("idempotencyKey", payload.optString("transactionId")).trim()
        val txId = payload.optString("transactionId", key).trim()
        val rewardId = payload.optString("rewardSource", payload.optString("rewardId")).trim()
        val crewSize = payload.optInt("crewSize", 0)
        val amount = if (payload.has("amountEb")) payload.optInt("amountEb", -1) else payload.optInt("amount", -1)
        val items = payload.optJSONArray("itemIds") ?: JSONArray()
        val currency = payload.optString("currency", "")
        if (accountId.isBlank() || campaignId.isBlank() || key.isBlank() || txId.isBlank() ||
            currency != "EUR") return deny("INVALID_SCOPED_WALLET_REQUEST")
        val charId = payload.optString("characterId").ifBlank { activeCharacterId().orEmpty() }
        if (charId.isBlank()) return deny("CHARACTER_ID_REQUIRED")
        val raw = storedCharacter(charId) ?: return deny("CHARACTER_NOT_FOUND")
        val c = JSONObject(raw)
        val storyCampaignId = c.optJSONObject("campaignState")?.optJSONObject("session")
            ?.optString("campaignId", c.optJSONObject("campaignState")?.optString("campaignId", "")) ?: ""
        if (storyCampaignId.isNotBlank() && storyCampaignId != campaignId) return deny("CAMPAIGN_SCOPE_MISMATCH")
        val planFailure = jacketPlanAndProvenance(c, rewardId, crewSize, items, amount)
        if (planFailure != null) return deny(planFailure)
        val campaign = campaignStateOf(c)
        val receipts = campaign.optJSONObject("walletReceiptsV3")
            ?: JSONObject().also { campaign.put("walletReceiptsV3", it) }
        val already = receipts.optJSONObject(key)
        if (already != null) {
            if (already.optString("accountId") != accountId ||
                already.optString("campaignId") != campaignId ||
                already.optString("rewardSource") != rewardId ||
                already.optInt("amount") != amount || already.optString("transactionId") != txId ||
                already.optInt("crewSize") != crewSize ||
                already.optJSONArray("itemIds")?.toString() != items.toString())
                return deny("IDEMPOTENCY_KEY_REUSE_MISMATCH")
            return JSONObject(already.toString()).put("replayed", true)
        }
        // Legacy entries are ambiguous without migration. Never silently repay a known transaction.
        if(walletPrefs.getString("tx:$key",null)!=null || walletPrefs.getString("tx:$txId",null)!=null)
            return deny("LEGACY_WALLET_RECEIPT_RECONCILIATION_REQUIRED")
        // Prevent a second key from paying the same unique reward or recovered item.
        val allNames = receipts.names() ?: JSONArray()
        for (i in 0 until allNames.length()) {
            val other = receipts.optJSONObject(allNames.optString(i)) ?: continue
            if (other.optString("transactionId") == txId) return deny("TRANSACTION_ID_REUSE")
            if (other.optString("rewardSource") == rewardId) {
                if (rewardId != "FALCO_ITEMS") return deny("REWARD_ALREADY_PAID")
                val paid = other.optJSONArray("itemIds") ?: JSONArray()
                for (j in 0 until paid.length()) for (k in 0 until items.length())
                    if (paid.optString(j) == items.optString(k)) return deny("RECOVERED_ITEM_ALREADY_PAID")
            }
        }
        val credit = CpredCampaignLedger.creditWallet(c,amount)
        if(!credit.optBoolean("ok"))return deny(credit.optString("reason"))
        val next = credit.getInt("balanceAfterEb")
        val updated = credit.getJSONObject("character")
        c.put("economy",updated.getJSONObject("economy")).put("eurobucks",next).put("cash",next)
        c.put("stateVersion",c.optLong("stateVersion",0L)+1L)
        val receipt = JSONObject()
            .put("ok", true).put("resolved", true).put("blocked", false).put("found", true)
            .put("durable", true).put("status", "committed").put("authority", "barbara-wallet-ledger")
            .put("campaignId", campaignId).put("accountId", accountId)
            .put("characterId", charId).put("transactionId", txId).put("idempotencyKey", key)
            .put("rewardSource", rewardId).put("rewardId", rewardId)
            .put("crewSize", crewSize).put("itemIds", JSONArray(items.toString()))
            .put("currency", "EUR").put("amount", amount).put("amountEb", amount)
            .put("adventure", "CEMK_THE_JACKET").put("balanceAfterEb", next)
            .put("stateVersion", c.optLong("stateVersion"))
            .put("committedAtEpochMs", System.currentTimeMillis())
        receipts.put(key, receipt)
        // Atomic Room upsert: credit and receipt are persisted in the SAME character JSON.
        runBlocking(Dispatchers.IO) {
            characters.upsert(CyberpunkCharacterEntity(charId, c.toString(), System.currentTimeMillis()))
        }
        return receipt
    }

    fun verifyRewardEligibility(payload: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        val rewardId = payload.optString("rewardSource", payload.optString("rewardId")).trim()
        val amount = if (payload.has("amountEb")) payload.optInt("amountEb", -1) else payload.optInt("amount", -1)
        val charId = payload.optString("characterId").ifBlank { activeCharacterId().orEmpty() }
        val c = if (charId.isNotBlank()) storedCharacter(charId)?.let { JSONObject(it) } else null
        val reason = if (c == null) "CHARACTER_NOT_FOUND" else jacketPlanAndProvenance(
            c, rewardId, payload.optInt("crewSize", 0), payload.optJSONArray("itemIds") ?: JSONArray(), amount)
        if (reason != null) return JSONObject().put("ok", false).put("resolved", false)
            .put("blocked", true).put("eligible", false).put("reason", reason)
        return JSONObject().put("ok", true).put("resolved", true).put("eligible", true)
            .put("authority", "barbara-rules-host").put("characterId", charId)
            .put("rewardId", rewardId).put("amountEb", amount)
    }

    fun verifyWorldTimeAdvance(payload: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        val days = payload.optInt("days", 0)
        val charId = payload.optString("characterId").ifBlank { activeCharacterId().orEmpty() }
        if (days !in 1..3650) {
            return JSONObject().put("ok", false).put("resolved", false).put("reason", "INVALID_DOWNTIME_DAYS")
        }
        val raw = if (charId.isNotBlank()) storedCharacter(charId) else null
        if (raw == null) {
            return JSONObject().put("ok", false).put("resolved", false).put("reason", "CHARACTER_NOT_FOUND")
        }
        val c = JSONObject(raw)
        val clock = normalizedWorldClock(c)
        val nextClock = clockAtElapsedSeconds(clock, clock.optLong("elapsedSeconds") + days.toLong() * 86400L)
        campaignStateOf(c).put("worldClock", nextClock)
        val nextDay = nextClock.optLong("day")
        val newMinutes = nextClock.optLong("elapsedMinutes")
        if (payload.optBoolean("fullRest", false)) applyRestHealing(c, days)
        expireStreetDrugsForClock(c, newMinutes)
        saveCharacter(charId, c.toString())

        return JSONObject()
            .put("ok", true)
            .put("resolved", true)
            .put("verified", true)
            .put("authority", "barbara-world-clock")
            .put("daysAdvanced", days)
            .put("currentDay", nextDay)
            .put("elapsedMinutes", newMinutes)
            .put("persisted", true)
    }

    fun resolveAdventureRuleAction(payload: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        val action = payload.optJSONObject("action") ?: JSONObject()
        val type = action.optString("type").uppercase().trim()
        val actionId = action.optString("id", "rule-${UUID.randomUUID()}")

        val charId = payload.optString("characterId").ifBlank { activeCharacterId().orEmpty() }
        if (charId.isBlank()) {
            return JSONObject()
                .put("ok", false).put("resolved", false).put("blocked", true)
                .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                .put("reason", "CHARACTER_ID_REQUIRED")
                .put("diagnostic", "Ação de regra exige identificador de personagem válido")
        }
        val rawChar = storedCharacter(charId)
        if (rawChar == null) {
            return JSONObject()
                .put("ok", false).put("resolved", false).put("blocked", true)
                .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                .put("reason", "CHARACTER_NOT_FOUND")
                .put("diagnostic", "Personagem '$charId' não encontrado no armazenamento durável SQLite")
        }
        val c = JSONObject(rawChar)
        // Same lock as saveCharacter; every committed adventure mutation advances the CAS version.
        fun persistAdventureMutation() {
            c.put("stateVersion", c.optLong("stateVersion", 0L) + 1L)
            runBlocking(Dispatchers.IO) {
                characters.upsert(CyberpunkCharacterEntity(charId, c.toString(), System.currentTimeMillis()))
            }
        }
        val stats = c.optJSONObject("stats") ?: return JSONObject()
            .put("ok", false).put("resolved", false).put("blocked", true)
            .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
            .put("reason", "INVALID_CHARACTER_STATS")
            .put("diagnostic", "Ficha do personagem '$charId' não possui bloco de atributos stats")
        val skills = c.optJSONObject("skills") ?: JSONObject().also { c.put("skills", it) }
        val derived = c.optJSONObject("derived") ?: JSONObject().also { c.put("derived", it) }

        // Wound state modifier (Core Book p. 186): Seriously Wounded = -2, Mortally Wounded = -4
        val maxHp = derived.optInt("maxHp", c.optInt("maxHp", 40))
        val currentHp = derived.optInt("hp", c.optInt("hp", maxHp))
        val woundPenalty = CpredAdventureDamageMath.woundPenalty(currentHp, maxHp)

        fun effectiveStat(name: String): Int {
            if (name == "EMP" && derived.has("humanity"))
                return CpredAdventureHumanity.profile(derived.optInt("humanity")).emp
            return stats.optInt(name, -1)
        }

        fun skillRank(name: String): Int {
            val spec = CpredAdventureSkills.find(name) ?: return 0
            if (spec.key == "medical_tech") {
                val medicine = CpredRoleAdvancement.stateOf(c,"medtech")?.optJSONObject("medicine")
                return if (CpredRoleAdvancement.rankOf(c,"medtech") > 0)
                    ((medicine?.optInt("pharmaceuticals", 0) ?: 0) + (medicine?.optInt("cryosystem", 0) ?: 0)).coerceIn(0, 10) else 0
            }
            if (skills.has(spec.key)) return skills.optInt(spec.key, 0).coerceIn(0, 10)
            for (key in skills.keys()) {
                if (CpredAdventureSkills.find(key)?.key == spec.key) return skills.optInt(key, 0).coerceIn(0, 10)
            }
            return 0
        }

        when (type) {
            "DICE_ROLL" -> {
                val formula = action.optString("formula", "1d10")
                if (!Regex("""^(\d{0,2}d(4|6|8|10|12|20)([+-]\d{1,4})?|\d{1,5})$""").matches(formula.trim().lowercase().replace(" ", ""))) {
                    return JSONObject().put("ok", false).put("resolved", false).put("blocked", true)
                        .put("reason", "INVALID_DICE_EXPRESSION")
                }
                val eval = evaluateDiceExpression(formula)
                return JSONObject()
                    .put("ok", true)
                    .put("resolved", true)
                    .put("blocked", false)
                    .put("authority", "barbara-host-bridge")
                    .put("actionId", actionId)
                    .put("type", type)
                    .put("formula", formula)
                    .put("rolls", JSONArray(eval.rolls))
                    .put("diceCount", eval.count)
                    .put("sides", eval.sides)
                    .put("sixesCount", eval.sixesCount)
                    .put("isCriticalInjuryTrigger", eval.isCriticalInjuryTrigger)
                    .put("naturalD10", eval.naturalD10 ?: JSONObject.NULL)
                    .put("extraD10", eval.extraD10 ?: JSONObject.NULL)
                    .put("isExplosion", eval.isD10Explosion)
                    .put("isBotch", eval.isD10Botch)
                    .put("roll", eval.total)
                    .put("total", eval.total)
                    .put("passed", true)
                    .put("outcome", "SUCCESS")
            }

            "COMBAT_START", "COMBAT", "COMBAT_SEQUENCE", "TACTICAL_COMBAT_SEQUENCE", "CLIMAX_COMBAT", "SECURITY_NET_AND_COMBAT", "COMBAT_IF_TRIGGERED" -> {
                val refVal = stats.optInt("REF", -1)
                if (refVal < 0) {
                    return JSONObject().put("ok", false).put("resolved", false).put("blocked", true)
                        .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                        .put("reason", "MISSING_REF_STAT")
                        .put("diagnostic", "Personagem '$charId' não possui atributo REF para iniciativa")
                }
                val d10 = evaluateDiceExpression("1d10")
                val initiative = refVal + d10.total + woundPenalty
                val combatState = c.optJSONObject("combatState") ?: JSONObject().also { c.put("combatState", it) }
                val flow = combatState.optJSONObject("flow") ?: JSONObject().also { combatState.put("flow", it) }
                flow.put("active", true).put("round", 1).put("turn", 1).put("playerInitiative", initiative)
                persistAdventureMutation()

                return JSONObject()
                    .put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("initiative", initiative).put("roll", d10.total).put("statRef", refVal).put("woundPenalty", woundPenalty)
                    .put("total", initiative).put("passed", true).put("outcome", "COMBAT_READY").put("persisted", true)
            }

            "COMBAT_RESOLUTION", "DAMAGE" -> {
                val txKey = action.optString("idempotencyKey", action.optString("id")).trim()
                if (txKey.isEmpty()) return JSONObject().put("ok", false).put("resolved", false)
                    .put("blocked", true).put("reason", "COMBAT_ACTION_ID_REQUIRED")
                val combatCampaign = campaignStateOf(c)
                val combatLedger = combatCampaign.optJSONObject("combatReceiptsV3")
                    ?: JSONObject().also { combatCampaign.put("combatReceiptsV3", it) }
                val formula = action.optString("formula", if (action.has("damageDice")) "${action.optInt("damageDice", 0)}d6" else "3d6").trim().lowercase()
                val attackType = action.optString("attackType").trim().lowercase()
                val isMelee = action.optBoolean("isMelee", attackType in listOf("melee", "martial_arts"))
                val isAp = action.optBoolean("armorPiercing", action.optBoolean("isAp", false))
                val location = action.optString("hitLocation", if (action.optBoolean("aimedHead", false)) "head" else "body").trim().lowercase()
                if (location !in setOf("body", "head") || (action.optBoolean("aimedHead", false) && location != "head"))
                    return JSONObject().put("ok", false).put("resolved", false).put("blocked", true).put("reason", "INVALID_DAMAGE_LOCATION")
                val request = JSONObject().put("formula", formula).put("attackType", attackType)
                    .put("isMelee", isMelee).put("armorPiercing", isAp).put("hitLocation", location)
                val prior = combatLedger.optJSONObject(txKey)
                if (prior != null) {
                    val original = prior.optJSONObject("damageRequest")
                    val matches = if (original != null) {
                        original.optString("formula") == formula && original.optString("attackType") == attackType &&
                            original.optBoolean("isMelee") == isMelee && original.optBoolean("armorPiercing") == isAp &&
                            original.optString("hitLocation") == location
                    } else prior.optString("formula").trim().lowercase() == formula && location == "body" &&
                        attackType.isBlank() && !isMelee && !isAp
                    if (prior.optString("type") != type || !matches) return JSONObject().put("ok", false)
                        .put("resolved", false).put("blocked", true).put("reason", "COMBAT_ACTION_ID_REUSED")
                    return JSONObject(prior.toString()).put("replayed", true)
                }
                if (!Regex("""^[1-9]\d?d6([+-]\d{1,4})?$""").matches(formula)) {
                    return JSONObject().put("ok", false).put("resolved", false).put("blocked", true)
                        .put("reason", "INVALID_CANONICAL_DAMAGE_DICE")
                }
                val eval = evaluateDiceExpression(formula)
                val rawDamage = eval.total
                val armorObj = c.optJSONObject("armor") ?: JSONObject().also { c.put("armor", it) }
                val fallbackSp = if (location == "head") derived.optInt("headSp", 0) else derived.optInt("sp", 0)
                val targetArmor = armorObj.optJSONObject(location) ?: JSONObject().put("sp", fallbackSp).also { armorObj.put(location, it) }
                val currentSp = targetArmor.optInt("sp", fallbackSp).coerceAtLeast(0)
                val baseDamage = CpredAdventureDamageMath.calculate(rawDamage, currentSp, attackType,
                    isMelee, isAp, eval.isCriticalInjuryTrigger)
                val criticalTriggered = eval.isCriticalInjuryTrigger || (currentHp <= 0 && baseDamage.penetration > 0)
                val damageMath = if (criticalTriggered == eval.isCriticalInjuryTrigger) baseDamage else
                    CpredAdventureDamageMath.calculate(rawDamage, currentSp, attackType, isMelee, isAp, criticalTriggered)
                val effectiveSp = damageMath.effectiveSp
                val penetratingDamage = damageMath.penetration
                val spAblation = damageMath.ablation
                val critBonusHp = damageMath.criticalBonus
                var critName: String? = null
                var critEffect: String? = null

                var critRoll: Int? = null
                if (criticalTriggered) {
                    val rolled = kotlin.random.Random.nextInt(1, 7) + kotlin.random.Random.nextInt(1, 7)
                    critRoll = rolled
                    val injury = CpredAdventureDamageMath.injury(location, rolled)
                    critName = injury.first
                    critEffect = injury.second
                }

                val totalHpLoss = CpredAdventureDamageMath.hpLoss(penetratingDamage, critBonusHp, location == "head")
                val newHp = maxOf(0, currentHp - totalHpLoss)
                val newSp = maxOf(0, currentSp - spAblation)

                derived.put("hp", newHp)
                derived.put(if (location == "head") "headSp" else "sp", newSp)
                c.put("hp", newHp)
                targetArmor.put("sp", newSp)

                if (critName != null) {
                    val injuries = derived.optJSONArray("criticalInjuries") ?: JSONArray().also { derived.put("criticalInjuries", it) }
                    injuries.put(JSONObject().put("name", critName).put("effect", critEffect)
                        .put("location", location).put("roll", critRoll).put("atEpochMs", System.currentTimeMillis()))
                }

                val newWoundState = CpredAdventureDamageMath.woundState(newHp, maxHp)
                derived.put("woundState", newWoundState)
                c.optJSONObject("combatState")?.optJSONObject("player")?.let { player ->
                    player.put("hp", newHp).put("woundState", newWoundState)
                    player.put(if (location == "head") "headSp" else "sp", newSp)
                    if (totalHpLoss > 0) player.put("stabilized", false)
                    derived.optJSONArray("criticalInjuries")?.let { player.put("criticalInjuries", JSONArray(it.toString())) }
                }
                if (totalHpLoss > 0) derived.put("stabilized", false)

                val receipt = JSONObject()
                    .put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("formula", formula).put("damageRequest", request).put("hitLocation", location)
                    .put("totalHpLoss", totalHpLoss).put("rolls", JSONArray(eval.rolls)).put("rawDamage", rawDamage)
                    .put("spBefore", currentSp).put("effectiveSp", effectiveSp).put("spAblated", spAblation).put("spAfter", newSp)
                    .put("penetratingDamage", penetratingDamage).put("critBonusHp", critBonusHp)
                    .put("criticalInjuryTriggered", criticalTriggered).put("criticalInjuryRoll", critRoll ?: JSONObject.NULL)
                    .put("criticalInjuryName", critName ?: JSONObject.NULL)
                    .put("criticalInjuryEffect", critEffect ?: JSONObject.NULL)
                    .put("hpBefore", currentHp).put("hpAfter", newHp).put("maxHp", maxHp).put("woundState", newWoundState)
                    .put("passed", true).put("outcome", "RESOLVED").put("persisted", true)
                combatLedger.put(txKey, receipt)
                persistAdventureMutation()
                return receipt
            }

            "OPPOSED_CHECK", "BAR_BRAWL_OPPOSED_CHECK" -> {
                val attackerSkill = action.optString("skill", "Brawling")
                val statName = CpredAdventureSkills.find(attackerSkill)?.stat ?: return JSONObject()
                    .put("ok", false).put("resolved", false).put("blocked", true).put("reason", "UNKNOWN_CANONICAL_SKILL")
                val statVal = effectiveStat(statName)
                if (statVal < 0) {
                    return JSONObject().put("ok", false).put("resolved", false).put("blocked", true)
                        .put("authority", "barbara-host-bridge").put("reason", "MISSING_STAT")
                        .put("diagnostic", "Atributo '$statName' ausente na ficha")
                }
                val skillVal = skillRank(attackerSkill)
                val atkD10 = evaluateDiceExpression("1d10")
                val attackerTotal = statVal + skillVal + atkD10.total + woundPenalty

                val defD10 = evaluateDiceExpression("1d10")
                val defenderStat = action.optInt("defenderStat", action.optInt("defenderBase", 10))
                val defenderTotal = defenderStat + defD10.total

                // Core Book p. 129: on tie Defender always wins
                val passed = attackerTotal > defenderTotal
                return JSONObject()
                    .put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("skill", attackerSkill).put("stat", statName).put("statVal", statVal).put("skillVal", skillVal)
                    .put("attackerRoll", atkD10.total).put("attackerTotal", attackerTotal)
                    .put("defenderStat", defenderStat).put("defenderRoll", defD10.total).put("defenderTotal", defenderTotal)
                    .put("total", attackerTotal).put("dv", defenderTotal)
                    .put("passed", passed)
                    .put("outcome", if (passed) "SUCCESS" else "FAILURE")
            }

            "NETRUN", "NET_ARCHITECTURE", "INTERFACE_CHECKS" -> {
                val denyNet = { reason: String ->
                    JSONObject().put("ok", false).put("resolved", false).put("blocked", true)
                        .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                        .put("reason", reason)
                }
                val interfaceRank = CpredRoleAdvancement.rankOf(c,"netrunner")
                if (interfaceRank == 0) return denyNet("NOT_A_NETRUNNER")
                if (interfaceRank !in 1..10) return denyNet("INVALID_INTERFACE_RANK")
                val operation = action.optString("operation", action.optString("netAction")).uppercase().trim()
                if (operation.isBlank()) return denyNet("NET_OPERATION_REQUIRED")
                // Only explicitly supported operations may alter the NET Architecture.
                val basicChecks = setOf("PATHFINDER", "BACKDOOR", "EYE_DEE", "CONTROL_NODE", "VIRUS")
                val special = setOf("JACK_IN", "JACK_OUT", "SLIDE", "ZAP")
                if (operation !in basicChecks && operation !in special)
                    return denyNet("UNIMPLEMENTED_NET_OPERATION")
                if (operation == "ZAP" || operation == "SLIDE")
                    return denyNet("NET_COMBAT_CONTEST_RESOLVER_REQUIRED")
                val key = action.optString("idempotencyKey", action.optString("id")).trim()
                val turnId = action.optString("netTurnId").trim()
                if (key.isEmpty() || turnId.isEmpty()) return denyNet("NET_TRANSACTION_AND_TURN_REQUIRED")
                val archId = action.optString("architectureId", action.optString("archId")).trim()
                if (!Regex("""^ssp_net_arch_0[1-6]$""").matches(archId))
                    return denyNet("UNVERIFIED_NET_ARCHITECTURE")
                val campaign = campaignStateOf(c)
                val state = campaign.optJSONObject("netrunState")
                    ?: JSONObject().also { campaign.put("netrunState", it) }
                val ledger = state.optJSONObject("actionReceiptsV3")
                    ?: JSONObject().also { state.put("actionReceiptsV3", it) }
                val replay = ledger.optJSONObject(key)
                if (replay != null) {
                    if (replay.optString("operation") != operation || replay.optString("netTurnId") != turnId ||
                        replay.optString("architectureId") != archId ||
                        (replay.has("floor") && replay.optInt("floor") != action.optInt("floor", 0)) ||
                        (replay.has("targetId") && replay.optString("targetId") != action.optString("targetId")) ||
                        (operation in basicChecks && replay.optInt("dv") != action.optInt("dv", action.optInt("difficulty", 0))))
                        return denyNet("NET_TRANSACTION_CONFLICT")
                    return JSONObject(replay.toString()).put("replayed", true)
                }
                val budget = when {
                    interfaceRank <= 3 -> 2
                    interfaceRank <= 6 -> 3
                    interfaceRank <= 9 -> 4
                    else -> 5
                }
                val existingTurn = state.optString("activeTurnId")
                if (state.optBoolean("jackedIn", false) && state.optString("activeArchitecture") != archId)
                    return denyNet("NET_ARCHITECTURE_SWITCH_WHILE_CONNECTED")
                val closedTurns = state.optJSONObject("closedNetTurns") ?: JSONObject().also { state.put("closedNetTurns", it) }
                if (existingTurn != turnId) {
                    if (closedTurns.optBoolean(turnId, false)) return denyNet("NET_TURN_ALREADY_CLOSED")
                    if (existingTurn.isNotBlank()) closedTurns.put(existingTurn, true)
                    state.put("activeTurnId", turnId)
                    state.put("actionsRemaining", budget)
                }
                val remaining = state.optInt("actionsRemaining", 0)
                if (remaining <= 0) return denyNet("NET_ACTION_BUDGET_EXHAUSTED")
                if (operation != "JACK_IN" && !state.optBoolean("jackedIn", false))
                    return denyNet("NETRUNNER_NOT_JACKED_IN")
                if (operation == "JACK_IN" && state.optBoolean("jackedIn", false))
                    return denyNet("ALREADY_JACKED_IN")
                val floor = action.optInt("floor", 0)
                val maxFloors = listOf(3, 3, 5, 6, 10, 9)[archId.last().digitToInt() - 1]
                if (operation in basicChecks && floor !in 1..maxFloors) return denyNet("NET_FLOOR_OUT_OF_RANGE")
                if (operation in setOf("EYE_DEE", "CONTROL_NODE", "VIRUS") && action.optString("targetId").isBlank())
                    return denyNet("NET_TARGET_ID_REQUIRED")
                if (operation in basicChecks && (!action.has("dv") && !action.has("difficulty")))
                    return denyNet("NET_OFFICIAL_DV_REQUIRED")
                val dv = action.optInt("dv", action.optInt("difficulty", 0))
                if (operation in basicChecks && dv < 0) return denyNet("INVALID_NET_DV")
                // Save architecture-specific progress before connecting to another site.
                val progressKeys = listOf("discoveredFloors", "unlockedPasswords", "identifiedFiles", "controlledNodes",
                    "installedViruses", "activeBlackIce", "clearedFloors")
                val previousArch = state.optString("activeArchitecture")
                if (operation == "JACK_IN" && previousArch != archId) {
                    val archive = state.optJSONObject("progressByArchitecture") ?: JSONObject().also { state.put("progressByArchitecture", it) }
                    if (previousArch.isNotBlank()) {
                        val snapshot = JSONObject()
                        for (field in progressKeys) state.optJSONArray(field)?.let { snapshot.put(field, JSONArray(it.toString())) }
                        archive.put(previousArch, snapshot)
                    }
                    val restored = archive.optJSONObject(archId)
                    for (field in progressKeys) {
                        val arr = restored?.optJSONArray(field)
                        if (arr == null) state.remove(field) else state.put(field, JSONArray(arr.toString()))
                    }
                }
                val d10 = evaluateDiceExpression("1d10")
                val total = interfaceRank + d10.total
                val passed = operation in special || total > dv
                val newRemaining = remaining - 1
                state.put("activeArchitecture", archId)
                state.put("interfaceRank", interfaceRank)
                state.put("netActionsBudget", budget)
                state.put("actionsRemaining", newRemaining)
                state.put("lastOperation", operation)
                state.put("lastPassed", passed)
                when (operation) {
                    "JACK_IN" -> state.put("jackedIn", true)
                    "JACK_OUT" -> {
                        val activeIce = state.optJSONArray("activeBlackIce") ?: JSONArray()
                        if (activeIce.length() != 0) return denyNet("UNSAFE_JACK_OUT_ICE_ATTACKS_NOT_RESOLVED")
                        state.put("jackedIn", false)
                    }
                    "PATHFINDER" -> if (passed) {
                        val seen = state.optJSONArray("discoveredFloors")
                            ?: JSONArray().also { state.put("discoveredFloors", it) }
                        if ((0 until seen.length()).none { seen.optInt(it) == floor }) seen.put(floor)
                    }
                    "BACKDOOR" -> if (passed) {
                        val unlocked = state.optJSONArray("unlockedPasswords")
                            ?: JSONArray().also { state.put("unlockedPasswords", it) }
                        if ((0 until unlocked.length()).none { unlocked.optInt(it) == floor }) unlocked.put(floor)
                    }
                    "EYE_DEE" -> if (passed) {
                        val files = state.optJSONArray("identifiedFiles")
                            ?: JSONArray().also { state.put("identifiedFiles", it) }
                        val target = action.optString("targetId")
                        if (target.isBlank()) return denyNet("NET_FILE_ID_REQUIRED")
                        if ((0 until files.length()).none { files.optString(it) == target }) files.put(target)
                    }
                    "CONTROL_NODE" -> if (passed) {
                        val nodes = state.optJSONArray("controlledNodes")
                            ?: JSONArray().also { state.put("controlledNodes", it) }
                        val target = action.optString("targetId")
                        if (target.isBlank()) return denyNet("NET_CONTROL_NODE_REQUIRED")
                        if ((0 until nodes.length()).none { nodes.optString(it) == target }) nodes.put(target)
                    }
                    "VIRUS" -> if (passed) {
                        val viruses = state.optJSONArray("installedViruses")
                            ?: JSONArray().also { state.put("installedViruses", it) }
                        val target = action.optString("targetId")
                        if (target.isBlank()) return denyNet("NET_VIRUS_TARGET_REQUIRED")
                        if ((0 until viruses.length()).none { viruses.optString(it) == target }) viruses.put(target)
                    }
                }
                val receipt = JSONObject().put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("architectureId", archId).put("operation", operation).put("netTurnId", turnId)
                    .put("floor", floor).put("targetId", action.optString("targetId"))
                    .put("interfaceRank", interfaceRank).put("netActionsBudget", budget)
                    .put("actionsRemaining", newRemaining).put("roll", d10.total).put("total", total)
                    .put("dv", dv).put("passed", passed).put("persisted", true)
                    .put("outcome", if (passed) "SUCCESS" else "FAILURE")
                receipt.put("stateVersion", c.optLong("stateVersion",0L)+1L)
                ledger.put(key, receipt)
                persistAdventureMutation()
                return receipt
            }

            "HUMANITY_CHECK" -> {
                if (!derived.has("humanity") && !c.has("humanity")) return JSONObject()
                    .put("ok", false).put("resolved", false).put("blocked", true).put("reason", "HUMANITY_STATE_REQUIRED")
                val currentHumanity = derived.optInt("humanity", c.optInt("humanity"))
                val profile = CpredAdventureHumanity.profile(currentHumanity)
                return JSONObject()
                    .put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("humanity", currentHumanity).put("emp", profile.emp)
                    .put("cyberpsychosis", profile.level).put("gmControl", profile.gmControl)
                    .put("passed", profile.emp > 0).put("outcome", if (profile.emp > 0) "SUCCESS" else "CYBERPSYCHOSIS")
            }

            "WORLD_TIME_ADVANCE" -> {
                val idempotencyKey = action.optString("idempotencyKey", action.optString("id")).trim()
                if (idempotencyKey.isEmpty()) return JSONObject().put("ok", false)
                    .put("resolved", false).put("blocked", true)
                    .put("reason", "WORLD_TIME_IDEMPOTENCY_KEY_REQUIRED")
                val receipts = campaignStateOf(c).optJSONObject("worldTimeReceiptsV3")
                    ?: JSONObject().also { campaignStateOf(c).put("worldTimeReceiptsV3", it) }
                val minutes = action.optLong("minutes", action.optLong("advanceMinutes", action.optInt("days", 0).toLong() * 1440L))
                if (minutes !in 1L..5256000L) return JSONObject().put("ok", false).put("resolved", false)
                    .put("blocked", true).put("reason", "INVALID_WORLD_TIME_ADVANCE")
                val existingTx = receipts.optJSONObject(idempotencyKey)
                if (existingTx != null) {
                    if (existingTx.has("requestedMinutes") && existingTx.optLong("requestedMinutes") != minutes)
                        return JSONObject().put("ok", false).put("resolved", false).put("blocked", true).put("reason", "WORLD_TIME_IDEMPOTENCY_CONFLICT")
                    return JSONObject(existingTx.toString()).put("replayed", true)
                }
                // Legacy preference keys were global; never replay another character's receipt.
                if (walletPrefs.getString("clock_tx:$idempotencyKey", null) != null)
                    return JSONObject().put("ok", false).put("resolved", false).put("blocked", true).put("reason", "LEGACY_CLOCK_RECEIPT_REQUIRES_REVIEW")
                val clock = normalizedWorldClock(c)
                val nextClock = clockAtElapsedSeconds(clock, clock.optLong("elapsedSeconds") + minutes * 60L)
                campaignStateOf(c).put("worldClock", nextClock)
                val newElapsed = nextClock.optLong("elapsedMinutes")
                val day = nextClock.optLong("day")
                val daysAdvanced = (minutes / 1440L).toInt()
                // Mere passage of time is not full rest. Healing is a separate explicit rule action.
                expireStreetDrugsForClock(c, newElapsed)

                val res = JSONObject()
                    .put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-world-clock").put("actionId", actionId).put("type", type)
                    .put("elapsedMinutes", newElapsed).put("elapsedSeconds", nextClock.optLong("elapsedSeconds"))
                    .put("requestedMinutes", minutes).put("daysAdvanced", daysAdvanced).put("day", day)
                    .put("passed", true).put("outcome", "TIME_ADVANCED").put("persisted", true)

                receipts.put(idempotencyKey, res)
                // Clock and its replay receipt share the same Room transaction.
                persistAdventureMutation()
                return res
            }

            "ACQUIRE_ROLE" -> {
                val deny = { reason: String -> JSONObject().put("ok",false).put("resolved",false).put("blocked",true).put("reason",reason) }
                val key = action.optString("idempotencyKey",action.optString("id")).trim()
                if (key.isBlank()) return deny("IP_TRANSACTION_REQUIRED")
                val role = action.optString("roleId").lowercase()
                val allocation = action.optJSONObject("allocation")
                val pharmaceutical = action.optString("pharmaceutical")
                val choice = CpredRoleAdvancement.choiceKey(allocation,pharmaceutical)
                val campaign = campaignStateOf(c)
                val ledger = campaign.optJSONObject("ipReceiptsV1") ?: JSONObject().also { campaign.put("ipReceiptsV1",it) }
                ledger.optJSONObject(key)?.let { prior ->
                    if (prior.optString("type") != type || prior.optString("role") != role || prior.optString("choiceKey") != choice) return deny("IP_TRANSACTION_CONFLICT")
                    return JSONObject(prior.toString()).put("replayed",true)
                }
                val result = CpredRoleAdvancement.acquire(c,role,allocation,pharmaceutical)
                if (!result.optBoolean("ok")) return deny(result.optString("reason"))
                val updated = result.getJSONObject("character")
                for (field in listOf("role","roleAbilityRank","roleAbilityState","roleAbilityStates","roleHistory","improvementPoints")) c.put(field,updated.get(field))
                val receipt = JSONObject().put("ok",true).put("resolved",true).put("blocked",false)
                    .put("authority","barbara-host-bridge").put("actionId",actionId).put("type",type)
                    .put("role",role).put("choiceKey",choice).put("rankAfter",1).put("ipSpent",60)
                    .put("ipAfter",c.getInt("improvementPoints")).put("passed",true).put("persisted",true).put("outcome","ROLE_ACQUIRED")
                ledger.put(key,receipt)
                persistAdventureMutation()
                return receipt
            }
            "IMPROVE_ROLE" -> {
                val deny = { reason: String -> JSONObject().put("ok", false).put("resolved", false).put("blocked", true).put("reason", reason) }
                val key = action.optString("idempotencyKey", action.optString("id")).trim()
                if (key.isBlank()) return deny("IP_TRANSACTION_REQUIRED")
                val role = action.optString("roleId",c.optString("role")).lowercase()
                if (role !in CpredRoleAdvancement.roles) return deny("UNKNOWN_ROLE")
                val allocation = action.optJSONObject("allocation")
                val pharmaceutical = action.optString("pharmaceutical", "")
                val requestKey = CpredRoleAdvancement.choiceKey(allocation, pharmaceutical)
                val campaign = campaignStateOf(c)
                val ledger = campaign.optJSONObject("ipReceiptsV1") ?: JSONObject().also { campaign.put("ipReceiptsV1", it) }
                ledger.optJSONObject(key)?.let { prior ->
                    if (prior.optString("type") != type || prior.optString("role") != role ||
                        prior.optString("choiceKey", "[]|") != requestKey) return deny("IP_TRANSACTION_CONFLICT")
                    return JSONObject(prior.toString()).put("replayed", true)
                }
                val rank = CpredRoleAdvancement.rankOf(c,role)
                val ip = c.optInt("improvementPoints", -1)
                if (rank !in 1..10 || ip < 0) return deny("INVALID_PROGRESSION_STATE")
                if (rank == 10) return deny("ROLE_RANK_CAP")
                val history = c.optJSONArray("roleHistory") ?: return deny("ROLE_HISTORY_REQUIRED")
                val active = (0 until history.length()).mapNotNull { history.optJSONObject(it) }.filter { it.optBoolean("active") }
                if (!CpredRoleAdvancement.validHistory(c)) return deny("ROLE_HISTORY_MISMATCH")
                val row = (0 until history.length()).mapNotNull { history.optJSONObject(it) }.firstOrNull { it.optString("role").equals(role,true) } ?: return deny("ROLE_HISTORY_MISMATCH")
                val next = rank + 1
                val cost = next * 60
                if (ip < cost) return deny("INSUFFICIENT_IP")
                val ability = CpredRoleAdvancement.stateOf(c,role) ?: JSONObject()
                val advanced = CpredRoleAdvancement.advance(role, rank, ability, allocation, pharmaceutical,
                    campaign.optJSONObject("market")?.optBoolean("nightMarketActive", false) == true)
                if (!advanced.optBoolean("ok")) return deny(advanced.optString("reason"))
                val states = c.optJSONObject("roleAbilityStates") ?: JSONObject().also { c.put("roleAbilityStates",it) }
                states.put(role,advanced.getJSONObject("state"))
                if (c.optString("role").equals(role,true)) c.put("roleAbilityState",advanced.getJSONObject("state")).put("roleAbilityRank",next)
                c.put("improvementPoints",ip-cost)
                row.put("rank",next)
                val receipt = JSONObject().put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("role", role).put("choiceKey", requestKey).put("rankBefore", rank).put("rankAfter", next).put("ipSpent", cost)
                    .put("ipAfter", ip - cost).put("passed", true).put("persisted", true).put("outcome", "ROLE_IMPROVED")
                ledger.put(key, receipt)
                persistAdventureMutation()
                return receipt
            }

            "IMPROVE_SKILL" -> {
                val deny = { reason: String -> JSONObject().put("ok", false).put("resolved", false)
                    .put("blocked", true).put("reason", reason) }
                val key = action.optString("idempotencyKey", action.optString("id")).trim()
                if (key.isBlank()) return deny("IP_TRANSACTION_REQUIRED")
                val requested = action.optString("skillId", action.optString("skill")).trim()
                val spec = CpredAdventureSkills.find(requested)
                val cultural = Regex("""^language_cultural_[a-z0-9_]+$""").matches(requested) && skills.has(requested)
                if ((spec == null && !cultural) || spec?.key == "medical_tech") return deny("UNKNOWN_IMPROVABLE_SKILL")
                val skillId = spec?.key ?: requested
                val campaign = campaignStateOf(c)
                val ledger = campaign.optJSONObject("ipReceiptsV1") ?: JSONObject().also { campaign.put("ipReceiptsV1", it) }
                val prior = ledger.optJSONObject(key)
                if (prior != null) {
                    if (prior.optString("type") != type || prior.optString("skillId") != skillId) return deny("IP_TRANSACTION_CONFLICT")
                    return JSONObject(prior.toString()).put("replayed", true)
                }
                val rank = if (skills.has(skillId)) skills.optInt(skillId, -1) else skillRank(skillId)
                val ip = c.optInt("improvementPoints", -1)
                if (rank !in 0..10 || ip < 0) return deny("INVALID_PROGRESSION_STATE")
                if (rank == 10) return deny("SKILL_RANK_CAP")
                val nextRank = rank + 1
                val cost = nextRank * (if (skillId in setOf("pilot_air", "martial", "autofire", "heavy_weapons", "demolitions", "electronics", "paramedic")) 40 else 20)
                if (ip < cost) return deny("INSUFFICIENT_IP")
                skills.put(skillId, nextRank)
                c.put("improvementPoints", ip - cost)
                val receipt = JSONObject().put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("skillId", skillId).put("rankBefore", rank).put("rankAfter", nextRank)
                    .put("ipSpent", cost).put("ipAfter", ip - cost).put("passed", true).put("persisted", true)
                    .put("outcome", "SKILL_IMPROVED")
                ledger.put(key, receipt)
                persistAdventureMutation()
                return receipt
            }

            "REST" -> {
                val denyRest = { reason: String -> JSONObject().put("ok", false).put("resolved", false)
                    .put("blocked", true).put("reason", reason) }
                val days = action.optInt("days", 1)
                val key = action.optString("idempotencyKey", action.optString("id")).trim()
                if (key.isBlank()) return denyRest("REST_TRANSACTION_REQUIRED")
                if (days !in 1..3650) return denyRest("INVALID_REST_DAYS")
                val campaign = campaignStateOf(c)
                val receipts = campaign.optJSONObject("restReceiptsV3") ?: JSONObject().also { campaign.put("restReceiptsV3", it) }
                val prior = receipts.optJSONObject(key)
                if (prior != null) {
                    if (prior.optInt("days") != days) return denyRest("REST_TRANSACTION_CONFLICT")
                    return JSONObject(prior.toString()).put("replayed", true)
                }
                val healResult = applyRestHealing(c, days)
                if (healResult.optString("reason") == "invalid-healing-state") return denyRest("INVALID_HEALING_STATE")
                val clock = normalizedWorldClock(c)
                val after = clockAtElapsedSeconds(clock, clock.optLong("elapsedSeconds") + days.toLong() * 86400L)
                campaign.put("worldClock", after)
                expireStreetDrugsForClock(c, after.optLong("elapsedMinutes"))
                val receipt = JSONObject()
                    .put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("days", days).put("healedHp", healResult.optInt("healed", 0))
                    .put("hpAfter", healResult.optInt("hpAfter", currentHp))
                    .put("healingReason", healResult.optString("reason", "healed"))
                    .put("elapsedMinutes", after.optLong("elapsedMinutes"))
                    .put("passed", true).put("outcome", "REST_COMPLETED").put("persisted", true)
                receipts.put(key, receipt)
                persistAdventureMutation()
                return receipt
            }

            "PURCHASE", "SALE" -> {
                val denyTrade = { reason: String ->
                    JSONObject().put("ok", false).put("resolved", false).put("blocked", true)
                        .put("authority", "barbara-host-bridge").put("type", type).put("actionId", actionId)
                        .put("reason", reason)
                }
                // A MISSION_REWARD is not a resale. It must use the verified campaign wallet.
                if (action.optString("operation").equals("MISSION_REWARD", true)) {
                    return denyTrade("MISSION_REWARD_REQUIRES_AUTHORITATIVE_WALLET")
                }
                val key = action.optString("idempotencyKey", action.optString("id")).trim()
                val itemId = action.optString("itemId").trim()
                val quantity = action.optInt("quantity", 1)
                if (key.isBlank()) return denyTrade("TRADE_IDEMPOTENCY_KEY_REQUIRED")
                if (itemId.isBlank()) return denyTrade("ITEM_ID_REQUIRED")
                if (quantity !in 1..100) return denyTrade("INVALID_TRADE_QUANTITY")
                val catalogItem = equipmentItem(itemId, c) ?: return denyTrade("UNKNOWN_CATALOG_ITEM")
                val catalogUnitPrice = catalogItem.optInt("priceEb",
                    catalogItem.optInt("costEb", catalogItem.optInt("price", -1)))
                if (catalogUnitPrice <= 0) return denyTrade("CANONICAL_ITEM_PRICE_REQUIRED")
                val campaign = campaignStateOf(c)
                val ledger = campaign.optJSONObject("tradeReceiptsV3")
                    ?: JSONObject().also { campaign.put("tradeReceiptsV3", it) }
                val replay = ledger.optJSONObject(key)
                if (replay != null) {
                    if (replay.optString("type") != type || replay.optString("itemId") != itemId ||
                        replay.optInt("quantity") != quantity) return denyTrade("TRADE_IDEMPOTENCY_CONFLICT")
                    return JSONObject(replay.toString()).put("replayed", true)
                }
                val balance = c.optJSONObject("economy")?.optInt("eurobucks", c.optInt("eurobucks", c.optInt("cash", -1))) ?: c.optInt("eurobucks", c.optInt("cash", -1))
                val reach = fixerReachRank(CpredRoleAdvancement.rankOf(c,"fixer"),campaign.optJSONObject("market")?.optBoolean("nightMarketActive",false)==true)
                val trade = CpredCampaignLedger.trade(c,catalogItem,type,quantity,priceCategoryRank(catalogUnitPrice)<=reach)
                if(!trade.optBoolean("ok"))return denyTrade(trade.optString("reason"))
                val total=trade.getInt("amountEb")
                if ((action.has("price") && action.optInt("price",-1)!=total)||(action.has("amount")&&action.optInt("amount",-1)!=total))
                    return denyTrade("TRADE_PRICE_MISMATCH")
                val updated=trade.getJSONObject("character")
                val newBalance=updated.getJSONObject("economy").getInt("eurobucks")
                for(field in listOf("inventory","economy","eurobucks","cash"))c.put(field,updated.get(field))
                val unitValue=catalogUnitPrice
                val receipt = JSONObject().put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("idempotencyKey", key).put("itemId", itemId).put("quantity", quantity)
                    .put("unitPrice", unitValue).put("unitQuantity",trade.getInt("unitQuantity")).put("currencySource",trade.getString("currencySource"))
                    .put("amountEb", total).put("cashBefore", balance)
                    .put("cashAfter", newBalance).put("passed", true).put("persisted", true)
                    .put("outcome", if (type == "PURCHASE") "PURCHASED" else "SOLD")
                // Receipt, inventory and balance live in ONE atomic Room row.
                ledger.put(key, receipt)
                persistAdventureMutation()
                return receipt
            }

            "CYBERWARE_INSTALL" -> {
                val denyInstall = { reason: String ->
                    JSONObject().put("ok", false).put("resolved", false).put("blocked", true)
                        .put("authority", "barbara-host-bridge").put("type", type).put("actionId", actionId)
                        .put("reason", reason)
                }
                val cyberwareId = action.optString("cyberwareId", action.optString("itemId")).trim()
                val txKey = action.optString("idempotencyKey", action.optString("id")).trim()
                if (cyberwareId.isEmpty()) return denyInstall("CYBERWARE_ID_REQUIRED")
                if (txKey.isEmpty()) return denyInstall("INSTALL_IDEMPOTENCY_KEY_REQUIRED")
                val item = equipmentItem(cyberwareId, c) ?: return denyInstall("UNKNOWN_CANONICAL_CYBERWARE")
                val itemType = item.optString("type", item.optString("category")).lowercase()
                if (!itemType.contains("cyber") && !item.has("humanityLoss") &&
                    !item.has("humanityLossDice")) return denyInstall("ITEM_NOT_CYBERWARE")
                val campaign = campaignStateOf(c)
                val ledger = campaign.optJSONObject("cyberwareInstallReceiptsV3")
                    ?: JSONObject().also { campaign.put("cyberwareInstallReceiptsV3", it) }
                val replay = ledger.optJSONObject(txKey)
                if (replay != null) {
                    if (replay.optString("cyberwareId") != cyberwareId ||
                        (replay.has("clinicianId") && replay.optString("clinicianId") != action.optString("clinicianId").trim()))
                        return denyInstall("INSTALL_IDEMPOTENCY_CONFLICT")
                    return JSONObject(replay.toString()).put("replayed", true)
                }
                val inv = c.optJSONArray("inventory") ?: return denyInstall("CYBERWARE_NOT_OWNED")
                var ownedRow: JSONObject? = null
                for (i in 0 until inv.length()) {
                    val row = inv.optJSONObject(i) ?: continue
                    if (row.optString("itemId", row.optString("id")) == cyberwareId &&
                        row.optInt("quantity", 1) > 0) { ownedRow = row; break }
                }
                if (ownedRow == null) return denyInstall("CYBERWARE_NOT_OWNED")
                val installed = c.optJSONArray("cyberware") ?: JSONArray().also { c.put("cyberware", it) }
                for (i in 0 until installed.length()) {
                    val other = installed.optJSONObject(i) ?: continue
                    if (other.optString("id") == cyberwareId && other.optBoolean("installed", true))
                        return denyInstall("CYBERWARE_ALREADY_INSTALLED")
                }
                val slot = item.optString("slot", item.optString("installationSlot")).trim()
                val capacity = c.optJSONObject("cyberwareSlots")?.optInt(slot, -1) ?: -1
                if (slot.isBlank() || capacity <= 0) return denyInstall("CYBERWARE_SLOT_CAPACITY_UNVERIFIED")
                val occupied = (0 until installed.length()).count { i ->
                    val other = installed.optJSONObject(i)
                    other != null && other.optString("slot") == slot && other.optBoolean("installed", true)
                }
                if (occupied >= capacity) return denyInstall("CYBERWARE_SLOT_FULL")
                val clinicianId = action.optString("clinicianId").trim()
                // Self-installation is only allowed at Mall tier; checked after reading the catalog.
                val clinicianRaw = if (clinicianId.isNotEmpty()) storedCharacter(clinicianId) else null
                if (clinicianRaw == null) return denyInstall("QUALIFIED_CLINICIAN_REQUIRED")
                val clinician = JSONObject(clinicianRaw)
                if (CpredRoleAdvancement.rankOf(clinician,"medtech") == 0) return denyInstall("MEDTECH_SURGERY_REQUIRED")
                val medicine = CpredRoleAdvancement.stateOf(clinician,"medtech")?.optJSONObject("medicine")
                val surgeryRank = if (medicine != null) (medicine.optInt("surgery", 0) * 2).coerceIn(0, 10) else
                    clinician.optJSONObject("roleAbilities")?.optInt("surgery", clinician.optInt("surgeryRank", 0)) ?: clinician.optInt("surgeryRank", 0)
                val tech = clinician.optJSONObject("stats")?.optInt("TECH", 0) ?: 0
                if (surgeryRank < 1 || tech < 1) return denyInstall("INSUFFICIENT_SURGICAL_SKILL")
                val tier = item.optString("typicalInstall", item.optString("surgeryTier")).lowercase()
                val dv = when (tier) {
                    "mall" -> 13
                    "clinic" -> 15
                    "hospital" -> 17
                    else -> return denyInstall("UNKNOWN_CANONICAL_SURGERY_TIER")
                }
                if (clinicianId == charId && tier != "mall") return denyInstall("SELF_INSTALL_ONLY_MALL")
                val surgeryRoll = evaluateDiceExpression("1d10")
                val total = tech + surgeryRank + surgeryRoll.total
                if (total <= dv) return denyInstall("CYBERWARE_SURGERY_FAILED")
                val humanityFormula = item.optString("humanityLossDice", "").lowercase().replace(Regex("\\s+"), "")
                val hl = when {
                    humanityFormula == "0" -> 0
                    humanityFormula.matches(Regex("""^[1-9]\d?d6([+-]\d+)?$""")) -> evaluateDiceExpression(humanityFormula).total
                    humanityFormula.matches(Regex("""^[1-9]\d?d6/2(roundup|rounddown)?$""")) -> {
                        val rolled = evaluateDiceExpression(humanityFormula.substringBefore("/")).total
                        if (humanityFormula.endsWith("rounddown")) rolled / 2 else (rolled + 1) / 2
                    }
                    humanityFormula.isEmpty() -> item.optInt("humanityLoss", item.optInt("humanityLossPreset", -1))
                    else -> return denyInstall("INVALID_CANONICAL_HUMANITY_DICE")
                }
                if (hl !in 0..100) return denyInstall("CANONICAL_HUMANITY_LOSS_REQUIRED")
                val currentHumanity = derived.optInt("humanity")
                val maximumHumanity = derived.optInt("maxHumanity", -1)
                if (!derived.has("humanity") || maximumHumanity < 0) return denyInstall("HUMANITY_STATE_REQUIRED")
                val nominal = item.optInt("humanityLossTypical", item.optInt("humanityLossPreset", item.optInt("humanityLoss", hl)))
                val borg = item.optBoolean("borgware", false) || item.optString("classification", item.optString("type")).equals("borgware", true)
                val maxReduction = CpredAdventureHumanity.penalty(nominal, borg, item.optBoolean("medicalGrade", false), item.optBoolean("maxHumanityPenaltyEligible", true))
                val newMaximum = (maximumHumanity - maxReduction).coerceAtLeast(0)
                val newHumanity = currentHumanity - hl
                val profile = CpredAdventureHumanity.profile(newHumanity)
                derived.put("baseEmp", derived.optInt("baseEmp", stats.optInt("EMP")))
                derived.put("maxHumanity", newMaximum).put("humanity", newHumanity)
                    .put("currentEmp", profile.emp).put("cyberpsychosis", profile.level).put("gmControl", profile.gmControl)
                c.put("humanity", newHumanity)
                val oldQuantity = ownedRow.optInt("quantity", 1)
                // Consume owned inventory atomically with installation and Humanity change.
                if (oldQuantity == 1) {
                    for (i in 0 until inv.length()) if (inv.optJSONObject(i) === ownedRow) { inv.remove(i); break }
                } else ownedRow.put("quantity", oldQuantity - 1)
                installed.put(JSONObject(item.toString()).put("id", cyberwareId).put("slot", slot).put("installed", true)
                    .put("hl", hl).put("humanityLossApplied", hl).put("humanityLossPreset", nominal).put("surgeryTier", tier))
                val receipt = JSONObject().put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("cyberwareId", cyberwareId).put("idempotencyKey", txKey).put("clinicianId", clinicianId)
                    .put("humanityLoss", hl).put("humanityAfter", derived.optInt("humanity"))
                    .put("surgeryDV", dv).put("surgeryTotal", total).put("slot", slot)
                    .put("passed", true).put("outcome", "INSTALLED").put("persisted", true)
                ledger.put(txKey, receipt)
                persistAdventureMutation()
                return receipt
            }

            "ROLLER_DERBY" -> {
                val dexVal = stats.optInt("DEX", -1)
                if (dexVal < 0) return JSONObject().put("ok", false).put("resolved", false).put("blocked", true).put("reason", "MISSING_DEX_STAT")
                val athleticsVal = skillRank("Athletics")
                val d10 = evaluateDiceExpression("1d10")
                val total = dexVal + athleticsVal + d10.total + woundPenalty
                val dvVal = action.optInt("dv", action.optInt("difficulty", 13))
                val passed = total > dvVal
                return JSONObject()
                    .put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("skill", "Athletics").put("roll", d10.total).put("total", total).put("dv", dvVal)
                    .put("passed", passed).put("outcome", if (passed) "SUCCESS" else "FAILURE")
            }

            "CHASE", "ESCAPE_SEQUENCE" -> {
                val refVal = stats.optInt("REF", -1)
                if (refVal < 0) return JSONObject().put("ok", false).put("resolved", false).put("blocked", true).put("reason", "MISSING_REF_STAT")
                val driveVal = skillRank("Drive Land Vehicle")
                val d10 = evaluateDiceExpression("1d10")
                val total = refVal + driveVal + d10.total + woundPenalty
                val dvVal = action.optInt("dv", action.optInt("difficulty", 13))
                val passed = total > dvVal
                return JSONObject()
                    .put("ok", true).put("resolved", true).put("blocked", false)
                    .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                    .put("skill", "Drive Land Vehicle").put("roll", d10.total).put("total", total).put("dv", dvVal)
                    .put("passed", passed).put("outcome", if (passed) "SUCCESS" else "FAILURE")
            }

            "SKILL_CHECK", "SKILL_CHECKS", "CYBERTECH_CHECK", "ATHLETICS_CHECK", "DISARM", "PARAMEDIC_OR_MEDICAL_TECH_CHECK", "DEDUCTION_OR_EDUCATION_CHECK", "CARGO_PROTECTION" -> {
                var rawSkill = action.optString("skill", "")
                if (rawSkill.isBlank()) {
                    rawSkill = when (type) {
                        "CYBERTECH_CHECK" -> "Cybertech"
                        "ATHLETICS_CHECK" -> "Athletics"
                        "DISARM" -> "Melee Weapon"
                        "PARAMEDIC_OR_MEDICAL_TECH_CHECK" -> "Paramedic"
                        "DEDUCTION_OR_EDUCATION_CHECK" -> "Deduction"
                        "CARGO_PROTECTION" -> "Tactics"
                        else -> "Perception"
                    }
                }

                if (!action.has("dv") && !action.has("difficulty")) {
                    return JSONObject()
                        .put("ok", false).put("resolved", false).put("blocked", true)
                        .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                        .put("reason", "MISSING_DIFFICULTY_DV")
                        .put("diagnostic", "Ação de perícia '$rawSkill' exige parâmetro explícito de dificuldade DV")
                }
                val dvVal = action.optInt("dv", action.optInt("difficulty", 13))

                val candidates = if (CpredAdventureSkills.find(rawSkill) != null) listOf(rawSkill) else
                    rawSkill.split("/", "|").map { it.trim() }.filter { it.isNotBlank() && !it.contains("alternative", ignoreCase = true) }
                var bestSkill = if (candidates.isNotEmpty()) candidates.first() else rawSkill
                var bestTotal = -999
                var bestStatName = "INT"
                var bestStatVal = 0
                var bestSkillVal = 0
                val d10 = evaluateDiceExpression("1d10")

                for (cand in (if (candidates.isNotEmpty()) candidates else listOf(rawSkill))) {
                    val spec = CpredAdventureSkills.find(cand) ?: continue
                    if (spec.key == "medical_tech" && CpredRoleAdvancement.rankOf(c,"medtech") == 0) continue
                    val sName = spec.stat
                    val sVal = effectiveStat(sName)
                    if (sVal >= 0) {
                        val skVal = skillRank(cand)
                        val curTotal = sVal + skVal + d10.total + woundPenalty
                        if (curTotal > bestTotal) {
                            bestTotal = curTotal
                            bestSkill = cand
                            bestStatName = sName
                            bestStatVal = sVal
                            bestSkillVal = skVal
                        }
                    }
                }

                if (bestTotal == -999) {
                    return JSONObject()
                        .put("ok", false).put("resolved", false).put("blocked", true)
                        .put("authority", "barbara-host-bridge").put("actionId", actionId).put("type", type)
                        .put("reason", "MISSING_SKILL_STAT")
                        .put("diagnostic", "Nenhum atributo associado à perícia '$rawSkill' foi encontrado na ficha")
                }

                val passed = bestTotal > dvVal // Beat the DV (Core p. 129)
                return JSONObject()
                    .put("ok", true)
                    .put("resolved", true)
                    .put("blocked", false)
                    .put("authority", "barbara-host-bridge")
                    .put("actionId", actionId)
                    .put("type", type)
                    .put("skill", bestSkill)
                    .put("stat", bestStatName)
                    .put("statVal", bestStatVal)
                    .put("skillVal", bestSkillVal)
                    .put("roll", d10.total)
                    .put("woundPenalty", woundPenalty)
                    .put("total", bestTotal)
                    .put("dv", dvVal)
                    .put("passed", passed)
                    .put("outcome", if (passed) "SUCCESS" else "FAILURE")
            }

            else -> {
                // FAIL-CLOSED: No silent fallback to Perception or fake rolls!
                return JSONObject()
                    .put("ok", false)
                    .put("resolved", false)
                    .put("blocked", true)
                    .put("authority", "barbara-host-bridge")
                    .put("actionId", actionId)
                    .put("type", type)
                    .put("reason", "UNRECOGNIZED_RULE_ACTION")
                    .put("diagnostic", "Tipo de ação de regra '$type' não possui resolvedor legítimo registrado no host")
            }
        }
    }

    // --- In-App Updater (braseiro.update/v1) with GitHub Query/Download, Cryptographic Signature (SHA256withRSA), SHA-256 Verification, Atomic Swap, Rollback & Save Preservation ---

    private fun updaterRootDir(): File = File(context.filesDir, "updates/cyberpunk-red").apply { mkdirs() }

    private fun verifyUpdatePackageSignature(
        systemId: String,
        updateId: String,
        versionName: String,
        sha256: String,
        signatureB64: String,
    ): Boolean = runCatching {
        if (signatureB64.isBlank()) return false
        val pubBytes = android.util.Base64.decode(UPDATER_PUBLIC_KEY_B64, android.util.Base64.DEFAULT)
        val keySpec = java.security.spec.X509EncodedKeySpec(pubBytes)
        val pubKey = java.security.KeyFactory.getInstance("RSA").generatePublic(keySpec)
        val sig = java.security.Signature.getInstance("SHA256withRSA")
        sig.initVerify(pubKey)
        val message = "braseiro.update/v1:$systemId:$updateId:$versionName:$sha256".toByteArray(Charsets.UTF_8)
        sig.update(message)
        val sigBytes = android.util.Base64.decode(signatureB64.trim(), android.util.Base64.DEFAULT)
        sig.verify(sigBytes)
    }.getOrDefault(false)

    private fun httpsGetGitHubJson(urlStr: String): String {
        var currentUrl = urlStr.trim()
        var redirects = 0
        while (redirects < 6) {
            val url = java.net.URL(currentUrl)
            require(url.protocol == "https") { "Apenas HTTPS é permitido no atualizador" }
            val host = url.host.lowercase()
            require(
                host == "github.com" ||
                    host == "api.github.com" ||
                    host.endsWith(".githubusercontent.com")
            ) { "Host não autorizado para atualização: $host" }
            val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "Braseiro-CyberpunkRED-Updater/4.1.72")
                setRequestProperty("Accept", "application/json, application/octet-stream, */*")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location") ?: error("Redirecionamento sem Location")
                currentUrl = java.net.URL(url, loc).toString()
                conn.disconnect()
                redirects += 1
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                error("HTTP $code ao consultar $currentUrl")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.also {
                conn.disconnect()
            }
        }
        error("Excesso de redirecionamentos ao consultar GitHub")
    }

    fun updaterStatus(): JSONObject = synchronized(canonicalTurnLock) {
        val root = updaterRootDir()
        val activeManifestFile = File(root, "active/manifest.json")
        val backupManifestFile = File(root, "backup_prev/manifest.json")
        val activeManifest = if (activeManifestFile.isFile) {
            runCatching { JSONObject(activeManifestFile.readText(Charsets.UTF_8)) }.getOrNull()
        } else null
        val activeCharId = activeCharacterId()
        val activeCharExists = activeCharId != null && storedCharacter(activeCharId) != null
        return JSONObject()
            .put("ok", true)
            .put("systemId", SYSTEM_ID)
            .put("baseVersionCode", BuildConfig.VERSION_CODE)
            .put("baseVersionName", BuildConfig.VERSION_NAME)
            .put("currentVersionCode", activeManifest?.optInt("versionCode", BuildConfig.VERSION_CODE) ?: BuildConfig.VERSION_CODE)
            .put("currentAppVersion", activeManifest?.optString("versionName", BuildConfig.VERSION_NAME) ?: BuildConfig.VERSION_NAME)
            .put("activeUpdate", activeManifest ?: JSONObject.NULL)
            .put("activeManifest", activeManifest ?: JSONObject.NULL)
            .put("activeFilesCount", activeManifest?.optInt("filesCount", 0) ?: 0)
            .put("rollbackAvailable", backupManifestFile.isFile || activeManifestFile.isFile)
            .put("hasRollbackBackup", backupManifestFile.isFile || activeManifestFile.isFile)
            .put("defaultManifestUrl", DEFAULT_GITHUB_UPDATE_MANIFEST_URL)
            .put("activeCharacterId", activeCharId ?: JSONObject.NULL)
            .put("activeSavePreserved", activeCharExists)
    }

    fun checkGitHubUpdate(manifestUrl: String? = null): JSONObject {
        val targetUrl = manifestUrl?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_GITHUB_UPDATE_MANIFEST_URL
        android.util.Log.i("CPRED_UPDATER", "checkGitHubUpdate: querying HTTPS manifest at $targetUrl")
        val raw = runBlocking(Dispatchers.IO) { httpsGetGitHubJson(targetUrl) }
        val manifest = JSONObject(raw)
        if (manifest.optString("format") != "braseiro.update.manifest/v1") {
            return JSONObject().put("ok", false).put("error", "INVALID_MANIFEST_FORMAT")
        }
        val sys = manifest.optString("systemId", "").lowercase()
        if (sys != SYSTEM_ID && sys != "cpred") {
            return JSONObject().put("ok", false).put("error", "INCOMPATIBLE_MANIFEST_SYSTEM_ID")
        }
        val latestVersionName = manifest.optString("latestVersionName", "")
        val latestVersionCode = manifest.optInt("latestVersionCode", 0)
        val updateId = manifest.optString("updateId", "")
        val packageUrl = manifest.optString("packageUrl", "")
        val sha256 = manifest.optString("sha256", "").lowercase()
        val signature = manifest.optString("signature", "")
        val signatureValid = verifyUpdatePackageSignature(SYSTEM_ID, updateId, latestVersionName, sha256, signature)
        if (!signatureValid) {
            android.util.Log.e("CPRED_UPDATER", "checkGitHubUpdate: manifest RSA signature invalid for $updateId")
            return JSONObject().put("ok", false).put("error", "MANIFEST_SIGNATURE_INVALID")
        }
        android.util.Log.i("CPRED_UPDATER", "checkGitHubUpdate: manifest verified OK (version=$latestVersionName, sha256=$sha256, signature=VALID)")
        val status = updaterStatus()
        val activeUpdate = status.optJSONObject("activeUpdate")
        val activeVersionName = activeUpdate?.optString("versionName", "") ?: ""
        val updateAvailable = latestVersionCode > BuildConfig.VERSION_CODE && activeVersionName != latestVersionName
        return JSONObject()
            .put("ok", true)
            .put("source", "github-releases")
            .put("manifestUrl", targetUrl)
            .put("updateAvailable", updateAvailable)
            .put("updateId", updateId)
            .put("latestVersionName", latestVersionName)
            .put("latestVersionCode", latestVersionCode)
            .put("packageUrl", packageUrl)
            .put("sha256", sha256)
            .put("signatureAlgorithm", manifest.optString("signatureAlgorithm", "SHA256withRSA"))
            .put("signatureVerified", true)
            .put("installedBaseVersionCode", BuildConfig.VERSION_CODE)
            .put("releaseNotes", manifest.optString("releaseNotes", ""))
    }

    fun downloadAndApplyGitHubUpdate(manifestUrl: String? = null): JSONObject {
        val check = checkGitHubUpdate(manifestUrl)
        if (!check.optBoolean("ok", false)) return check
        val packageUrl = check.optString("packageUrl", "")
        if (packageUrl.isBlank()) {
            return JSONObject().put("ok", false).put("error", "MISSING_PACKAGE_URL")
        }
        android.util.Log.i("CPRED_UPDATER", "downloadAndApplyGitHubUpdate: downloading package payload from $packageUrl")
        val rawPkg = runBlocking(Dispatchers.IO) { httpsGetGitHubJson(packageUrl) }
        android.util.Log.i("CPRED_UPDATER", "downloadAndApplyGitHubUpdate: payload received (${rawPkg.length} chars)")
        val pkgJson = JSONObject(rawPkg)
        if (pkgJson.optString("sha256", "").lowercase() != check.optString("sha256", "").lowercase()) {
            return JSONObject().put("ok", false).put("error", "MANIFEST_PACKAGE_SHA256_MISMATCH")
        }
        val applied = applyUpdatePackage(pkgJson)
        if (!applied.optBoolean("ok", false)) return applied
        return applied
            .put("downloadedFromGitHub", true)
            .put("manifestUrl", check.optString("manifestUrl"))
            .put("packageUrl", packageUrl)
            .put("releaseNotes", check.optString("releaseNotes"))
    }

    fun applyUpdatePackage(payload: JSONObject): JSONObject = synchronized(canonicalTurnLock) {
        val format = payload.optString("format", "braseiro.update/v1")
        if (format != "braseiro.update/v1") {
            return JSONObject().put("ok", false).put("error", "INVALID_UPDATE_FORMAT")
        }
        val targetSystem = payload.optString("systemId", "").lowercase()
        if (targetSystem != SYSTEM_ID && targetSystem != "cpred") {
            return JSONObject().put("ok", false).put("error", "INCOMPATIBLE_SYSTEM_ID")
        }
        val minVersionCode = payload.optInt("minVersionCode", 4100)
        val maxVersionCode = payload.optInt("maxVersionCode", 999999)
        if (BuildConfig.VERSION_CODE < minVersionCode || BuildConfig.VERSION_CODE > maxVersionCode) {
            return JSONObject().put("ok", false).put("error", "INCOMPATIBLE_VERSION_RANGE")
        }
        val updateId = payload.optString("updateId", "upd-${System.currentTimeMillis()}").trim()
        val versionName = payload.optString("versionName", "4.1.72-hotfix").trim()
        val versionCode = payload.optInt("versionCode", 417201)
        val filesObj = payload.optJSONObject("files") ?: return JSONObject().put("ok", false).put("error", "MISSING_UPDATE_FILES")
        if (filesObj.length() == 0) {
            return JSONObject().put("ok", false).put("error", "EMPTY_UPDATE_FILES")
        }

        val declaredSha256 = payload.optString("sha256", "").trim().lowercase()
        val sortedPaths = filesObj.keys().asSequence().toList().sorted()
        val canonicalConcat = buildString {
            for (relPath in sortedPaths) {
                if (relPath.contains("..") || relPath.startsWith("/")) {
                    return JSONObject().put("ok", false).put("error", "UNSAFE_UPDATE_PATH: $relPath")
                }
                append(relPath).append('\n').append(filesObj.optString(relPath, "")).append('\n')
            }
        }
        val computedSha256 = MessageDigest.getInstance("SHA-256")
            .digest(canonicalConcat.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        if (declaredSha256.isEmpty() || declaredSha256 != computedSha256) {
            android.util.Log.w("CPRED_UPDATER", "applyUpdatePackage: SHA-256 mismatch! declared=$declaredSha256, computed=$computedSha256")
            return JSONObject()
                .put("ok", false)
                .put("error", "UPDATE_SHA256_MISMATCH")
                .put("expectedSha256", declaredSha256)
                .put("computedSha256", computedSha256)
        }
        android.util.Log.i("CPRED_UPDATER", "applyUpdatePackage: SHA-256 validated ($computedSha256)")

        val signatureB64 = payload.optString("signature", "").trim()
        if (!verifyUpdatePackageSignature(SYSTEM_ID, updateId, versionName, computedSha256, signatureB64)) {
            android.util.Log.w("CPRED_UPDATER", "applyUpdatePackage: SHA256withRSA signature invalid for $updateId")
            return JSONObject()
                .put("ok", false)
                .put("error", "UPDATE_SIGNATURE_INVALID")
                .put("computedSha256", computedSha256)
        }
        android.util.Log.i("CPRED_UPDATER", "applyUpdatePackage: SHA256withRSA signature verified OK for $updateId")

        val preBackup = runCatching { createWorldBackup("pre_update_${updateId}") }.getOrNull()

        val root = updaterRootDir()
        val stagingDir = File(root, "staging")
        val activeDir = File(root, "active")
        val backupDir = File(root, "backup_prev")

        if (stagingDir.exists()) stagingDir.deleteRecursively()
        stagingDir.mkdirs()

        for (relPath in sortedPaths) {
            val content = filesObj.optString(relPath, "")
            val dest = File(stagingDir, relPath)
            dest.parentFile?.mkdirs()
            dest.writeText(content, Charsets.UTF_8)
        }

        val manifest = JSONObject()
            .put("format", "braseiro.update/v1")
            .put("updateId", updateId)
            .put("systemId", SYSTEM_ID)
            .put("versionName", versionName)
            .put("version", versionName)
            .put("versionCode", versionCode)
            .put("sha256", computedSha256)
            .put("signatureAlgorithm", "SHA256withRSA")
            .put("signatureVerified", true)
            .put("installedBaseVersionCode", BuildConfig.VERSION_CODE)
            .put("filesCount", sortedPaths.size)
            .put("appliedAtEpochMs", System.currentTimeMillis())
            .put("preUpdateBackup", preBackup?.optString("name") ?: JSONObject.NULL)
        File(stagingDir, "manifest.json").writeText(manifest.toString(2), Charsets.UTF_8)

        if (backupDir.exists()) backupDir.deleteRecursively()
        if (activeDir.exists()) {
            require(activeDir.renameTo(backupDir)) { "Falha ao mover atualização anterior para backup_prev" }
        }
        require(stagingDir.renameTo(activeDir)) { "Falha ao ativar pacote de atualização" }

        return updaterStatus()
            .put("applied", true)
            .put("appliedVersion", versionName)
            .put("filesWritten", sortedPaths.size)
            .put("updateId", updateId)
            .put("sha256", computedSha256)
            .put("signatureVerified", true)
            .put("installedBaseVersionCode", BuildConfig.VERSION_CODE)
    }

    fun rollbackUpdatePackage(): JSONObject = synchronized(canonicalTurnLock) {
        val root = updaterRootDir()
        val activeDir = File(root, "active")
        val backupDir = File(root, "backup_prev")
        if (activeDir.exists()) activeDir.deleteRecursively()
        if (backupDir.exists()) {
            require(backupDir.renameTo(activeDir)) { "Falha ao restaurar backup_prev" }
        }
        return updaterStatus().put("rolledBack", true)
    }

}

// Pure deterministic Core damage arithmetic for the canonical adventure host.
// Brawling uses full SP; melee weapons and martial arts use half SP (rounded up).
// A critical injury deals five bonus HP damage independently of penetration.
object CpredAdventureDamageMath {
    data class Result(val effectiveSp: Int, val penetration: Int, val ablation: Int, val criticalBonus: Int)
    fun woundState(hp: Int, maxHp: Int): String = when {
        hp <= 0 -> "Mortally Wounded"
        hp < (maxHp.toLong() + 1L) / 2L -> "Seriously Wounded"
        hp < maxHp -> "Lightly Wounded"
        else -> "Unhurt"
    }
    fun woundPenalty(hp: Int, maxHp: Int): Int = when (woundState(hp, maxHp)) {
        "Mortally Wounded" -> -4
        "Seriously Wounded" -> -2
        else -> 0
    }
    fun hpLoss(penetration: Int, criticalBonus: Int, head: Boolean): Int =
        penetration * (if (head) 2 else 1) + criticalBonus
    // IDs follow the separate core body/head tables; effect text is descriptive, not an automated modifier.
    fun injury(location: String, roll: Int): Pair<String, String> {
        require(roll in 2..12)
        return if (location == "head") when (roll) {
            2 -> "Lost Eye" to "Olho perdido"
            3 -> "Brain Injury" to "Lesão cerebral"
            4 -> "Damaged Eye" to "Olho danificado"
            5 -> "Concussion" to "Concussão"
            6 -> "Broken Jaw" to "Mandíbula quebrada"
            7 -> "Foreign Object" to "Objeto estranho na cabeça"
            8 -> "Whiplash" to "Lesão cervical"
            9 -> "Cracked Skull" to "Crânio rachado"
            10 -> "Damaged Ear" to "Ouvido danificado"
            11 -> "Crushed Windpipe" to "Traqueia esmagada"
            else -> "Lost Ear" to "Orelha perdida"
        } else when (roll) {
            2 -> "Dismembered Arm" to "Braço decepado"
            3 -> "Dismembered Hand" to "Mão decepada"
            4 -> "Collapsed Lung" to "Pulmão colapsado"
            5 -> "Broken Ribs" to "Costelas quebradas"
            6 -> "Broken Arm" to "Braço quebrado"
            7 -> "Foreign Object" to "Objeto estranho no corpo"
            8 -> "Broken Leg" to "Perna quebrada"
            9 -> "Torn Muscle" to "Músculo rompido"
            10 -> "Spinal Injury" to "Lesão espinhal"
            11 -> "Crushed Fingers" to "Dedos esmagados"
            else -> "Dismembered Leg" to "Perna decepada"
        }
    }
    fun calculate(rawDamage: Int, sp: Int, attackType: String, isMelee: Boolean,
                  armorPiercing: Boolean, critical: Boolean): Result {
        val type = attackType.trim().lowercase().replace('-', '_').replace(' ', '_')
        val brawling = type in setOf("brawling", "brawl", "briga")
        val halfSp = !brawling && (isMelee || type in setOf("melee", "melee_weapon", "martial_arts"))
        val armor = sp.coerceAtLeast(0)
        val effective = if (halfSp) (armor + 1) / 2 else armor
        val penetration = (rawDamage - effective).coerceAtLeast(0)
        val ablation = if (penetration > 0) minOf(armor, if (armorPiercing) 2 else 1) else 0
        return Result(effective, penetration, ablation, if (critical) 5 else 0)
    }
}

// Canonical skill aliases shared by generic adventure checks, from MASTER_SKILLS.
object CpredAdventureSkills {
    data class Skill(val key: String, val stat: String, val aliases: List<String>)
    private fun normalize(value: String): String = java.text.Normalizer.normalize(value.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("""\p{M}+"""), "").replace(Regex("""[^a-z0-9]+"""), " ").trim()
    private val skills = listOf(
        Skill("concentration", "WILL", listOf("Concentração")),
        Skill("conceal", "INT", listOf("Ocultar/Revelar Objeto", "conceal/reveal objects", "conceal reveal object")),
        Skill("lipread", "INT", listOf("Leitura Labial", "lip reading")),
        Skill("perception", "INT", listOf("Percepção")),
        Skill("tracking", "INT", listOf("Rastreamento")),
        Skill("athletics", "DEX", listOf("Atletismo")),
        Skill("contortionist", "DEX", listOf("Contorcionismo")),
        Skill("dance", "DEX", listOf("Dança")),
        Skill("endurance", "WILL", listOf("Resistência")),
        Skill("resist", "WILL", listOf("Resistir Tortura/Drogas", "resist torture/drugs", "resist torture drugs", "resist_torture_drugs")),
        Skill("stealth", "DEX", listOf("Furtividade")),
        Skill("drive_land", "REF", listOf("Condução Terrestre", "drive land vehicle", "drive land")),
        Skill("pilot_air", "REF", listOf("Pilotar Veículo Aéreo", "pilot air vehicle")),
        Skill("pilot_sea", "REF", listOf("Pilotar Veículo Marítimo", "pilot sea vehicle")),
        Skill("riding", "REF", listOf("Montaria")),
        Skill("accounting", "INT", listOf("Contabilidade")),
        Skill("animal", "INT", listOf("Lidar com Animais", "animal handling")),
        Skill("bureaucracy", "INT", listOf("Burocracia")),
        Skill("business", "INT", listOf("Negócios")),
        Skill("composition", "INT", listOf("Composição")),
        Skill("criminology", "INT", listOf("Criminologia")),
        Skill("cryptography", "INT", listOf("Criptografia")),
        Skill("deduction", "INT", listOf("Dedução")),
        Skill("education", "INT", listOf("Educação")),
        Skill("gamble", "INT", listOf("Jogatina")),
        Skill("language_street", "INT", listOf("Idioma (Streetslang)", "language", "streetslang", "language streetslang")),
        Skill("library", "INT", listOf("Pesquisa em Biblioteca", "library search")),
        Skill("local_home", "INT", listOf("Especialista Local (Seu Bairro)", "local expert")),
        Skill("science", "INT", listOf("Ciência")),
        Skill("tactics", "INT", listOf("Tática")),
        Skill("wilderness", "INT", listOf("Sobrevivência no Ermo", "wilderness survival")),
        Skill("brawling", "DEX", listOf("Briga", "brawl")),
        Skill("evasion", "DEX", listOf("Evasão")),
        Skill("martial", "DEX", listOf("Artes Marciais", "martial arts")),
        Skill("melee", "DEX", listOf("Arma Corpo a Corpo", "melee weapon")),
        Skill("acting", "COOL", listOf("Atuação")),
        Skill("instrument", "TECH", listOf("Tocar Instrumento", "play instrument")),
        Skill("archery", "REF", listOf("Arco e Flecha")),
        Skill("autofire", "REF", listOf("Fogo Automático")),
        Skill("handgun", "REF", listOf("Pistolas")),
        Skill("heavy_weapons", "REF", listOf("Armas Pesadas")),
        Skill("shoulder", "REF", listOf("Armas de Ombro", "shoulder arms")),
        Skill("bribery", "COOL", listOf("Suborno")),
        Skill("conversation", "EMP", listOf("Conversa")),
        Skill("human_perception", "EMP", listOf("Percepção Humana")),
        Skill("interrogation", "COOL", listOf("Interrogatório")),
        Skill("persuasion", "COOL", listOf("Persuasão")),
        Skill("grooming", "COOL", listOf("Cuidados Pessoais", "personal grooming")),
        Skill("streetwise", "COOL", listOf("Manha das Ruas")),
        Skill("trading", "COOL", listOf("Negociação")),
        Skill("wardrobe", "COOL", listOf("Vestuário e Estilo", "wardrobe & style", "wardrobe style")),
        Skill("air_tech", "TECH", listOf("Tecnologia de Veículos Aéreos", "air vehicle tech")),
        Skill("basic_tech", "TECH", listOf("Tecnologia Básica")),
        Skill("cybertech", "TECH", listOf("Cybertech")),
        Skill("demolitions", "TECH", listOf("Demolições")),
        Skill("electronics", "TECH", listOf("Eletrônica/Segurança", "electronic/security tech", "electronics security", "electronic security tech")),
        Skill("first_aid", "TECH", listOf("Primeiros Socorros")),
        Skill("forgery", "TECH", listOf("Falsificação")),
        Skill("land_tech", "TECH", listOf("Tecnologia de Veículos Terrestres", "land vehicle tech")),
        Skill("art", "TECH", listOf("Pintar/Desenhar/Esculpir", "paint/draw/sculpt")),
        Skill("paramedic", "TECH", listOf("Paramédico")),
        Skill("photo", "TECH", listOf("Fotografia/Filme", "photography/film")),
        Skill("pick_lock", "TECH", listOf("Arrombamento")),
        Skill("pick_pocket", "TECH", listOf("Bater Carteira")),
        Skill("sea_tech", "TECH", listOf("Tecnologia de Veículos Marítimos", "sea vehicle tech")),
        Skill("weaponstech", "TECH", listOf("Tecnologia de Armas", "weapons tech")),
        Skill("medical_tech", "TECH", listOf("Medical Tech", "Tecnologia Médica"))
    )
    private val byAlias = skills.flatMap { skill -> (skill.aliases + skill.key).map { normalize(it) to skill } }.toMap()
    fun find(name: String): Skill? = byAlias[normalize(name)]
}

// Same thresholds as cpred_humanity.js; EMP base remains an immutable creation stat.
object CpredAdventureHumanity {
    data class Profile(val emp: Int, val level: String, val gmControl: Boolean)
    fun profile(humanity: Int): Profile {
        val emp = (humanity / 10).coerceAtLeast(0)
        val level = when { humanity < 0 -> "extreme_cyberpsychosis"; emp == 0 -> "cyberpsychosis"; emp == 1 -> "dissociative_borderline_cyberpsychosis"; emp == 2 -> "borderline_dissociative"; else -> "none" }
        return Profile(emp, level, humanity < 0)
    }
    fun penalty(nominal: Int, borgware: Boolean, medicalGrade: Boolean, eligible: Boolean): Int =
        if (medicalGrade || !eligible || nominal <= 0) 0 else if (borgware) 4 else 2
    fun maxHumanity(character: JSONObject): Int {
        val baseEmp = (character.optJSONObject("stats")?.optInt("EMP", 0) ?: 0).coerceAtLeast(0)
        val cyberware = character.optJSONArray("cyberware") ?: JSONArray()
        var totalPenalty = 0
        for (i in 0 until cyberware.length()) {
            val item = cyberware.optJSONObject(i) ?: continue
            if (!item.optBoolean("installed", true)) continue
            val medicalGrade = item.optBoolean("medicalGrade", false)
            val eligible = item.optBoolean("maxHumanityPenaltyEligible", true)
            val nominal = listOf("humanityLossTypical", "humanityLossPreset", "humanityLoss")
                .firstNotNullOfOrNull { k -> item.opt(k)?.toString()?.toIntOrNull() } ?: 0
            val classification = item.optString("classification", item.optString("type", "")).lowercase()
            val borgware = item.optBoolean("borgware", false) || classification == "borgware"
            totalPenalty += penalty(nominal, borgware, medicalGrade, eligible)
        }
        return (baseEmp * 10 - totalPenalty).coerceAtLeast(0)
    }
}

// Native Role advancement mirrors the reviewed JS adapter. No state mutation on rejection.
object CpredRoleAdvancement {
    val roles = setOf("solo", "netrunner", "tech", "medtech", "media", "lawman", "exec", "fixer", "nomad", "rockerboy")
    fun rankOf(c: JSONObject, role: String): Int {
        if (role !in roles) return 0
        if (c.optString("role").equals(role,true)) return c.optInt("roleAbilityRank",0)
        val history = c.optJSONArray("roleHistory") ?: return 0
        return (0 until history.length()).mapNotNull { history.optJSONObject(it) }.firstOrNull { it.optString("role").equals(role,true) }?.optInt("rank",0) ?: 0
    }
    fun stateOf(c: JSONObject,role: String): JSONObject? =
        if(c.optString("role").equals(role,true)) c.optJSONObject("roleAbilityState") else c.optJSONObject("roleAbilityStates")?.optJSONObject(role)
    fun validHistory(c: JSONObject): Boolean {
        val history = c.optJSONArray("roleHistory") ?: return false
        val rows = (0 until history.length()).mapNotNull { history.optJSONObject(it) }
        if (rows.size != history.length() || rows.isEmpty() || rows.size > roles.size) return false
        val seen = mutableSetOf<String>()
        if (rows.any { val role=it.optString("role").lowercase(); val rank=it.opt("rank"); role !in roles || !seen.add(role) || rank !is Number || rank.toDouble()!=rank.toInt().toDouble() || rank.toInt() !in 1..10 }) return false
        val active = rows.filter { it.optBoolean("active") }
        return active.size==1 && active[0].optString("role").equals(c.optString("role"),true) && active[0].optInt("rank")==c.optInt("roleAbilityRank")
    }
    fun acquire(c: JSONObject,role: String,allocation: JSONObject?,pharmaceutical: String): JSONObject {
        fun deny(reason:String)=JSONObject().put("ok",false).put("reason",reason)
        if (!validHistory(c)) return deny("ROLE_HISTORY_MISMATCH")
        if (role !in roles) return deny("UNKNOWN_ROLE")
        if (rankOf(c,role)>0) return deny("ROLE_ALREADY_OWNED")
        val h=c.getJSONArray("roleHistory")
        for(i in 0 until h.length()) {
            val row=h.getJSONObject(i);val oldRole=row.getString("role").lowercase()
            if(row.getInt("rank")<4)return deny("PREVIOUS_ROLE_RANK_FOUR_REQUIRED")
            if(stateOf(c,oldRole)==null)return deny("INVALID_EXISTING_ROLE_STATE")
        }
        val ip=c.optInt("improvementPoints",-1)
        if(ip<60)return deny(if(ip<0)"INVALID_PROGRESSION_STATE" else "INSUFFICIENT_IP")
        val state=JSONObject()
        when(role) {
            "solo" -> { val a=points(allocation,soloKeys,1,1) ?: return deny("INVALID_COMBAT_AWARENESS");if(!soloValid(a))return deny("INVALID_COMBAT_AWARENESS");state.put("combatAwareness",a) }
            "tech" -> state.put("maker",points(allocation,makerKeys,1,2) ?: return deny("INVALID_MAKER_INCREMENT"))
            "medtech" -> { val a=points(allocation,medicineKeys,1,1) ?: return deny("INVALID_MEDICINE_INCREMENT");val known=JSONArray();if(a.getInt("pharmaceuticals")>0){if(pharmaceutical !in pharmaceuticals)return deny("PHARMACEUTICAL_CHOICE_REQUIRED");known.put(pharmaceutical)};state.put("medicine",a).put("pharmaceuticalAccess",known) }
            "netrunner" -> state.put("interfaceRank",1)
            "lawman" -> state.put("backup",JSONObject().put("attempts",JSONArray()).put("pending",JSONArray()).put("allies",JSONArray()))
            "media" -> state.put("credibility",JSONObject().put("rank",1).put("tier",0).put("passiveDv",7).put("activeDv",13).put("believability",2).put("denominator",10))
            "fixer" -> state.put("operator",JSONObject().put("rank",1).put("reachCategoryRank",2).put("haggle","ten_percent").put("nightMarketEligible",false).put("midnightMarketEligible",false))
            "rockerboy" -> state.put("charismaticImpact",JSONObject().put("rank",1).put("tier",1).put("convertDv",JSONObject().put("single",8).put("smallGroup",10).put("hugeGroup",12)))
            "exec" -> state.put("teamwork",JSONObject().put("rank",1).put("businesswear",true).put("housing","corporate_conapt").put("traumaTeam",JSONObject.NULL).put("teamSlots",0)).put("teamMembers",JSONArray())
            "nomad" -> state.put("moto",JSONObject().put("rank",1).put("skillBonus",1).put("familyVehicleLimit",1).put("controlSkills",JSONArray(listOf("drive_land","pilot_air","pilot_sea"))).put("techSkills",JSONArray(listOf("land_tech","air_tech","sea_tech")))).put("familyVehiclePermissions",JSONArray()).put("pendingMotoChoices",1)
        }
        val next=JSONObject(c.toString())
        val states=next.optJSONObject("roleAbilityStates") ?: JSONObject()
        states.put(next.getString("role").lowercase(),next.getJSONObject("roleAbilityState")).put(role,state)
        val history=next.getJSONArray("roleHistory")
        for(i in 0 until history.length())history.getJSONObject(i).put("active",false)
        history.put(JSONObject().put("role",role).put("rank",1).put("active",true))
        next.put("roleAbilityStates",states).put("role",role).put("roleAbilityRank",1).put("roleAbilityState",state).put("improvementPoints",ip-60)
        return JSONObject().put("ok",true).put("character",next)
    }
    private val soloKeys = listOf("damageDeflection", "fumbleRecovery", "initiativeReaction", "precisionAttack", "spotWeakness", "threatDetection")
    private val makerKeys = listOf("field", "upgrade", "fabrication", "invention")
    private val medicineKeys = listOf("surgery", "pharmaceuticals", "cryosystem")
    private val pharmaceuticals = setOf("antibiotic", "rapidetox", "speedheal", "stim", "surge")
    fun choiceKey(allocation: JSONObject?, pharmaceutical: String): String {
        val ordered = JSONArray()
        allocation?.keys()?.asSequence()?.toList()?.sorted()?.forEach { ordered.put(JSONArray().put(it).put(allocation.get(it))) }
        return ordered.toString() + "|" + pharmaceutical
    }
    private fun points(input: JSONObject?, keys: List<String>, rank: Int, total: Int): JSONObject? {
        if (input == null || input.keys().asSequence().any { it !in keys }) return null
        val out = JSONObject()
        for (key in keys) {
            val value = if (input.has(key)) input.opt(key) else 0
            if (value !is Number || value.toDouble() != value.toInt().toDouble() || value.toInt() !in 0..rank) return null
            out.put(key, value.toInt())
        }
        return if (keys.sumOf { out.getInt(it) } == total) out else null
    }
    private fun soloValid(a: JSONObject) = a.getInt("damageDeflection") % 2 == 0 &&
        a.getInt("fumbleRecovery") in setOf(0,4) && a.getInt("precisionAttack") in setOf(0,3,6,9)
    private fun medicineValid(a: JSONObject) = a.getInt("pharmaceuticals") <= 5 && a.getInt("cryosystem") <= 5
    private fun incremental(old: JSONObject, next: JSONObject, keys: List<String>) =
        keys.all { next.getInt(it) - old.getInt(it) in 0..1 }
    private fun slots(rank: Int) = when { rank >= 9 -> 3; rank >= 5 -> 2; rank >= 3 -> 1; else -> 0 }
    fun advance(role: String, oldRank: Int, original: JSONObject, allocation: JSONObject?, pharmaceutical: String, nightMarket: Boolean = false): JSONObject {
        fun deny(reason: String) = JSONObject().put("ok", false).put("reason", reason)
        if (role !in roles || oldRank !in 1..9) return deny("INVALID_PROGRESSION_STATE")
        val rank = oldRank + 1
        val state = JSONObject(original.toString())
        when (role) {
            "solo" -> {
                val old = points(state.optJSONObject("combatAwareness"), soloKeys, oldRank, oldRank) ?: return deny("INVALID_EXISTING_ROLE_STATE")
                if (!soloValid(old)) return deny("INVALID_EXISTING_ROLE_STATE")
                val next = points(allocation, soloKeys, rank, rank) ?: return deny("INVALID_COMBAT_AWARENESS")
                if (!soloValid(next)) return deny("INVALID_COMBAT_AWARENESS")
                state.put("combatAwareness", next)
            }
            "tech" -> {
                val old = points(state.optJSONObject("maker"), makerKeys, oldRank, oldRank*2) ?: return deny("INVALID_EXISTING_ROLE_STATE")
                val next = points(allocation, makerKeys, rank, rank*2) ?: return deny("INVALID_MAKER_INCREMENT")
                if (!incremental(old,next,makerKeys)) return deny("INVALID_MAKER_INCREMENT")
                state.put("maker",next)
            }
            "medtech" -> {
                val old = points(state.optJSONObject("medicine"),medicineKeys,oldRank,oldRank) ?: return deny("INVALID_EXISTING_ROLE_STATE")
                if (!medicineValid(old)) return deny("INVALID_EXISTING_ROLE_STATE")
                val next = points(allocation,medicineKeys,rank,rank) ?: return deny("INVALID_MEDICINE_INCREMENT")
                if (!medicineValid(next) || !incremental(old,next,medicineKeys)) return deny("INVALID_MEDICINE_INCREMENT")
                if (next.getInt("pharmaceuticals") > old.getInt("pharmaceuticals")) {
                    val known = state.optJSONArray("pharmaceuticalAccess") ?: JSONArray()
                    if (pharmaceutical !in pharmaceuticals || (0 until known.length()).any { known.optString(it) == pharmaceutical }) return deny("PHARMACEUTICAL_CHOICE_REQUIRED")
                    known.put(pharmaceutical); state.put("pharmaceuticalAccess", known)
                }
                state.put("medicine", next)
            }
            "netrunner" -> {
                if (state.has("interfaceRank") && state.optInt("interfaceRank") != oldRank) return deny("INVALID_EXISTING_ROLE_STATE")
                state.put("interfaceRank",rank)
            }
            "lawman" -> Unit
            "media" -> {
                val tier = when { rank <= 2 -> 0; rank <= 4 -> 1; rank <= 6 -> 2; else -> 3 }
                state.put("credibility",JSONObject().put("rank",rank).put("tier",tier)
                    .put("passiveDv",listOf(7,9,11,13)[tier]).put("activeDv",listOf(13,15,17,21)[tier])
                    .put("believability",listOf(2,3,5,7)[tier]).put("denominator",10))
            }
            "fixer" -> {
                val reach = if (nightMarket && rank >= 5) 8 else when { rank <= 2 -> 2; rank <= 6 -> 5; rank <= 8 -> 6; rank == 9 -> 7; else -> 8 }
                val haggle = when { rank <= 2 -> "ten_percent"; rank <= 4 -> "buy5_get1"; rank <= 6 -> "job_pay_plus20"; rank <= 8 -> "half_now_half_month"; rank == 9 -> "twenty_percent"; else -> "dangerous_job_double" }
                state.put("operator",JSONObject().put("rank",rank).put("reachCategoryRank",reach).put("haggle",haggle)
                    .put("nightMarketEligible",rank>=5).put("midnightMarketEligible",rank>=9))
            }
            "rockerboy" -> state.put("charismaticImpact",JSONObject().put("rank",rank).put("tier",(rank+1)/2)
                .put("convertDv",JSONObject().put("single",8).put("smallGroup",10).put("hugeGroup",12)))
            "exec" -> {
                val team = JSONObject().put("rank",rank).put("businesswear",true)
                    .put("housing",if(rank>=7) "beaverville_house" else "corporate_conapt")
                    .put("traumaTeam",when {rank>=8 -> "executive"; rank>=6 -> "silver"; else -> JSONObject.NULL})
                    .put("teamSlots",slots(rank))
                state.put("teamwork",team)
                if(slots(rank)>slots(oldRank)) state.put("pendingTeamChoices",state.optInt("pendingTeamChoices",0)+slots(rank)-slots(oldRank))
            }
            "nomad" -> {
                state.put("moto",JSONObject().put("rank",rank).put("skillBonus",rank)
                    .put("familyVehicleLimit",if(rank==10) JSONObject.NULL else 1)
                    .put("controlSkills",JSONArray(listOf("drive_land","pilot_air","pilot_sea")))
                    .put("techSkills",JSONArray(listOf("land_tech","air_tech","sea_tech"))))
                state.put("pendingMotoChoices",state.optInt("pendingMotoChoices",0)+1)
            }
        }
        return JSONObject().put("ok",true).put("state",state)
    }
}

// Shared pure transitions: explicit, local session adjudication and one canonical wallet balance.
object CpredCampaignLedger {
    private fun deny(reason:String)=JSONObject().put("ok",false).put("resolved",false).put("blocked",true).put("reason",reason)
    private fun intValue(value:Any?):Int? {
        if(value !is Number || value.toDouble()!=value.toInt().toDouble())return null
        return value.toInt()
    }
    private fun same(a:Any?,b:Any?):Boolean {
        if(a is JSONObject && b is JSONObject){
            val keys=a.keys().asSequence().toSet()
            return keys==b.keys().asSequence().toSet() && keys.all{same(a.opt(it),b.opt(it))}
        }
        if(a is JSONArray && b is JSONArray)return a.length()==b.length() && (0 until a.length()).all{same(a.opt(it),b.opt(it))}
        if(a is Number && b is Number)return a.toDouble()==b.toDouble()
        return a==b
    }
    fun sameProgression(previous:JSONObject,next:JSONObject):Boolean {
        if((previous.opt("improvementPoints")?:0)!=(next.opt("improvementPoints")?:0))return false
        for(key in listOf("sessionIpReceiptsV1","ipReceiptsV1")){
            val a=previous.optJSONObject("campaignState")?.optJSONObject(key)?:JSONObject()
            val b=next.optJSONObject("campaignState")?.optJSONObject(key)?:JSONObject()
            if(!same(a,b))return false
        }
        return true
    }
    // Same market price and pack quantity as the canonical economy adapter.
    fun trade(c:JSONObject,item:JSONObject,type:String,quantity:Int,marketAllowed:Boolean):JSONObject {
        val id=item.optString("id")
        val price=intValue(item.opt("priceEb")?:item.opt("costEb")?:item.opt("price"))?:return deny("CANONICAL_ITEM_PRICE_REQUIRED")
        val unit=intValue(item.opt("quantity")?:1)?:return deny("INVALID_TRADE_QUANTITY")
        if(id.isBlank()||type !in setOf("PURCHASE","SALE")||quantity !in 1..100||price<=0||unit<=0||price>Int.MAX_VALUE/quantity||unit>Int.MAX_VALUE/quantity)return deny("INVALID_CANONICAL_PRICE_OR_QUANTITY")
        val total=price*quantity;val units=unit*quantity
        val out=JSONObject(c.toString());val economy=out.optJSONObject("economy")?:JSONObject()
        val cash=intValue(economy.opt("eurobucks")?:out.opt("eurobucks")?:out.opt("cash"))?:return deny("CHARACTER_BALANCE_REQUIRED")
        val budget=intValue(economy.opt("equipmentBudget")?:0)?:return deny("INVALID_EQUIPMENT_BUDGET")
        if(cash<0||budget<0)return deny("INVALID_TRADE_BALANCE")
        val inv=out.optJSONArray("inventory")?:JSONArray()
        fun matches(row:JSONObject)=row.optString("itemId",row.optString("id"))==id
        fun protected(row:JSONObject)=listOf("equipped","installed","bound","nonTransferable").any{row.optBoolean(it)}
        var balance=cash;var remainingBudget=budget;var currency="eurobucks"
        if(type=="PURCHASE"){
            if(budget>=total){remainingBudget-=total;currency="equipmentBudget"}else{
                if(!marketAllowed)return deny("MARKET_ACCESS_INSUFFICIENT")
                if(cash<total)return deny("INSUFFICIENT_FUNDS")
                balance-=total
            }
            val stackable=item.optString("category") in setOf("ammo","consumable")
            val stack=if(stackable)(0 until inv.length()).mapNotNull{inv.optJSONObject(it)}.firstOrNull{matches(it)&&!protected(it)}else null
            if(stack!=null){val have=intValue(stack.opt("quantity")?:1)?:return deny("INVALID_OWNED_QUANTITY");if(have<0||have>Int.MAX_VALUE-units)return deny("INVENTORY_QUANTITY_OVERFLOW");stack.put("quantity",have+units)}
            else inv.put(JSONObject().put("itemId",id).put("quantity",units).put("equipped",false).put("ammo",item.opt("magazine")?:JSONObject.NULL))
        }else{
            if(cash>Int.MAX_VALUE-total)return deny("BALANCE_OVERFLOW")
            var available=0L
            for(idx in 0 until inv.length()){
                val row=inv.optJSONObject(idx)?:continue
                if(!matches(row))continue
                if(protected(row))return deny("ITEM_NOT_TRANSFERABLE")
                val have=intValue(row.opt("quantity")?:1)?:return deny("INVALID_OWNED_QUANTITY")
                if(have<0)return deny("INVALID_OWNED_QUANTITY")
                available+=have.toLong()
            }
            if(available<units)return deny(if(available==0L)"ITEM_NOT_OWNED" else "INSUFFICIENT_OWNED_QUANTITY")
            var left=units
            for(idx in inv.length()-1 downTo 0){
                if(left==0)break
                val row=inv.optJSONObject(idx)?:continue
                if(!matches(row))continue
                val have=row.optInt("quantity",1);val take=minOf(have,left);left-=take
                if(have==take)inv.remove(idx)else row.put("quantity",have-take)
            }
            balance+=total
        }
        economy.put("eurobucks",balance).put("equipmentBudget",remainingBudget)
        out.put("inventory",inv).put("economy",economy).put("cash",balance).put("eurobucks",balance)
        return JSONObject().put("ok",true).put("character",out).put("amountEb",total).put("unitQuantity",unit).put("currencySource",currency)
    }
    fun creditWallet(c:JSONObject,amount:Int):JSONObject {
        val old=intValue(c.optJSONObject("economy")?.opt("eurobucks")?:c.opt("eurobucks")?:c.opt("cash"))
            ?:return deny("INVALID_OR_OVERFLOWED_BALANCE")
        if(old<0||amount<=0||amount>Int.MAX_VALUE-old)return deny("INVALID_OR_OVERFLOWED_BALANCE")
        val out=JSONObject(c.toString());val balance=old+amount
        val economy=out.optJSONObject("economy")?:JSONObject()
        economy.put("eurobucks",balance);out.put("economy",economy).put("eurobucks",balance).put("cash",balance)
        return JSONObject().put("ok",true).put("balanceAfterEb",balance).put("character",out)
    }
    fun awardSession(c:JSONObject,evidence:JSONObject):JSONObject {
        val id=evidence.optString("sessionId").trim();val campaignId=evidence.optString("campaignId").trim()
        val rationale=evidence.optString("rationale").trim();val amount=intValue(evidence.opt("amount"))
        if(!Regex("^[A-Za-z0-9_.:-]{1,120}$").matches(id)||!Regex("^[A-Za-z0-9_.:-]{1,120}$").matches(campaignId))return deny("SESSION_SCOPE_REQUIRED")
        if(evidence.opt("confirmed")!=true||rationale.isBlank()||rationale.length>1000)return deny("EXPLICIT_ADJUDICATION_REQUIRED")
        if(amount==null||amount<=0)return deny("INVALID_IP_AWARD")
        val state=c.optJSONObject("campaignState")?:return deny("CAMPAIGN_SCOPE_REQUIRED")
        val actual=state.optJSONObject("session")?.optString("campaignId")?.takeIf{it.isNotBlank()}?:state.optString("campaignId")
        if(actual!=campaignId)return deny("CAMPAIGN_SCOPE_MISMATCH")
        val previous=state.optJSONObject("sessionIpReceiptsV1")?.optJSONObject(id)
        if(previous!=null){
            if(previous.optString("campaignId")!=campaignId||previous.optInt("amount")!=amount||previous.optString("rationale")!=rationale)return deny("IP_SESSION_ALREADY_AWARDED")
            return JSONObject().put("ok",true).put("resolved",true).put("replayed",true).put("receipt",JSONObject(previous.toString())).put("improvementPoints",c.optInt("improvementPoints"))
        }
        val ip=intValue(c.opt("improvementPoints"))?:return deny("INVALID_PROGRESSION_STATE")
        if(ip<0||amount>Int.MAX_VALUE-ip)return deny("INVALID_PROGRESSION_STATE")
        val next=JSONObject(c.toString());val campaign=next.getJSONObject("campaignState")
        val receipts=campaign.optJSONObject("sessionIpReceiptsV1")?:JSONObject().also{campaign.put("sessionIpReceiptsV1",it)}
        val receipt=JSONObject().put("sessionId",id).put("campaignId",campaignId).put("amount",amount).put("rationale",rationale).put("ipBefore",ip).put("ipAfter",ip+amount).put("authority","explicit-session-adjudication")
        receipts.put(id,receipt);next.put("improvementPoints",ip+amount)
        return JSONObject().put("ok",true).put("resolved",true).put("receipt",receipt).put("character",next)
    }
}

// Pure native validation of NET turn transitions, including the disconnected zero-budget state.
object CpredNetStateGuard {
    fun validBudget(used:Int,max:Int,base:Int,sixgun:Boolean,disconnect:Boolean):Boolean =
        if(disconnect) used==0 && max==0 else base in 2..5 && max in 2..(base+if(sixgun)1 else 0) && used in 0..max
    fun validTurn(before:Int,after:Int,claimedBefore:Int,claimedAfter:Int):Boolean =
        before>=1 && before<Int.MAX_VALUE && after==before+1 && claimedBefore==before && claimedAfter==after
}
