from pathlib import Path
import sys, shutil

def apply(root):
    root = Path(root)
    here = Path(__file__).parent
    java = root / 'app/src/main/java/com/braseiro/cyberpunkred'
    app = root / 'app/src/main/assets/web/app'
    
    # 1. Update BarbaraRuntime.kt with canonical rules parity
    if (here / 'native/BarbaraRuntime.kt').exists():
        (java / 'BarbaraRuntime.kt').write_bytes((here / 'native/BarbaraRuntime.kt').read_bytes())
        print('Updated BarbaraRuntime.kt with definitive rules parity resolver')
        
    # 2. Update web assets: adventure_engine_v2.js and cyberpunk_host_adapters.js
    adv_v2 = app / 'adventure_engine_v2.js'
    if adv_v2.exists():
        s = adv_v2.read_text(encoding='utf-8')
        old_clause = "const requiredBlocked = (r?.ok !== true || r?.resolved !== true || r?.blocked === true);"
        new_clause = "const requiredBlocked = (r?.ok !== true || r?.resolved !== true || r?.blocked === true || r?.passed === false || r?.success === false);"
        if old_clause in s:
            s = s.replace(old_clause, new_clause)
            adv_v2.write_text(s, encoding='utf-8')
            print('Patched adventure_engine_v2.js requiredBlocked check')

    adapters = app / 'cyberpunk_host_adapters.js'
    if adapters.exists():
        s = adapters.read_text(encoding='utf-8')
        # Register audited progression actions without replacing unrelated packaged bridge logic.
        old_actions = "'WORLD_TIME_ADVANCE','ITEM_USE',"
        new_actions = "'WORLD_TIME_ADVANCE','ITEM_USE','IMPROVE_SKILL','IMPROVE_ROLE','ACQUIRE_ROLE',"
        if new_actions not in s:
            if s.count(old_actions) != 1:
                raise RuntimeError("Packaged bridge action registry anchor missing or ambiguous")
            s = s.replace(old_actions, new_actions)
            adapters.write_text(s, encoding='utf-8')
        old_timeout = "requestBrowserResolver(action, payload, 80)"
        new_timeout = "requestBrowserResolver(action, payload, 5000)"
        if old_timeout in s:
            s = s.replace(old_timeout, new_timeout)
            adapters.write_text(s, encoding='utf-8')
            print('Patched cyberpunk_host_adapters.js timeout to 5000ms')
            
    # Wire committed combat round consumption into the existing world pulse.
    round_adapters = list(app.parent.rglob('cyberpunk_host_adapters.js'))
    if len(round_adapters) != 1:
        raise RuntimeError(f'Expected one round host adapter, found {len(round_adapters)}')
    round_adapter = round_adapters[0]
    round_text = round_adapter.read_text(encoding='utf-8')
    round_anchor = '      const day=Number(clock.day||0),elapsed=Number(clock.elapsedMinutes||0);'
    reviewed_round = (here.parent / 'adventure-engine' / 'runtime' / 'cyberpunk_host_adapters.js').read_text(encoding='utf-8')
    round_begin = '      const character=this.getCharacter?.(),roundAudit=character?.combatState?.lastResolution;'
    if reviewed_round.count(round_begin) != 1 or reviewed_round.count(round_anchor) != 1:
        raise RuntimeError('Reviewed combat pulse bridge missing')
    if round_begin not in round_text:
        if round_text.count(round_anchor) != 1:
            raise RuntimeError('Packaged combat pulse anchor missing or ambiguous')
        round_fragment = reviewed_round[reviewed_round.index(round_begin):reviewed_round.index(round_anchor)]
        round_adapter.write_text(round_text.replace(round_anchor, round_fragment + round_anchor, 1), encoding='utf-8')
    print('Campaign audited combat pulse bridge installed')

    # Campaign audit: copy only known, compatible packaged modules.
    for folder, names in (
        ('adapter', ('character_rules.js', 'cpred_role_abilities.js', 'cpred_netrun.js', 'cpred_humanity.js', 'cpred_therapy.js')),
        ('runtime', ('adventure_engine.js', 'adventure_engine_v2.js', 'single_shot_pack_registry.js', 'single_shot_pregen_factory.js')),
    ):
      for name in names:
        source = here.parent / 'adventure-engine' / folder / name
        targets = list(app.parent.rglob(name))
        if len(targets) != 1:
            raise RuntimeError(f'Expected exactly one packaged {name}, found {len(targets)}')
        target = targets[0]
        original = target.read_text(encoding='utf-8')
        updated = source.read_text(encoding='utf-8')
        import re
        exports = lambda text: set(re.findall(r'export\s+(?:async\s+)?(?:function|const|class|let)\s+(\w+)', text))
        if not exports(original).issubset(exports(updated)):
            raise RuntimeError(f'Packaged {name} has exports missing in reviewed adapter: {exports(original)-exports(updated)}')
        for dependency in re.findall(r"from\s+['\"](\./[^'\"]+)['\"]", updated):
            if not (target.parent / dependency).is_file():
                raise RuntimeError(f'Unresolved packaged dependency {dependency} in {name}')
        target.write_text(updated, encoding='utf-8')
        print(f'Campaign audited adapter copied: {target.relative_to(app.parent)}')

    # Add the audited day-clock bridge to the packaged controller without
    # replacing unrelated Android-specific controller methods.
    controller_name = 'cyberpunk_adventure_controller_v2.js'
    controller_targets = list(app.parent.rglob(controller_name))
    if len(controller_targets) != 1:
        raise RuntimeError(f'Expected one packaged controller, found {len(controller_targets)}')
    controller_target = controller_targets[0]
    controller_text = controller_target.read_text(encoding='utf-8')
    controller_reviewed = (here.parent / 'adventure-engine' / 'runtime' / controller_name).read_text(encoding='utf-8')
    begin = '  // BEGIN CPRED AUDITED WORLD CLOCK BRIDGE'
    end = '  // END CPRED AUDITED WORLD CLOCK BRIDGE'
    if controller_reviewed.count(begin) != 1 or controller_reviewed.count(end) != 1:
        raise RuntimeError('Reviewed controller bridge markers missing')
    fragment = controller_reviewed[controller_reviewed.index(begin):controller_reviewed.index(end) + len(end)]
    if begin not in controller_text:
        import re
        anchors = list(re.finditer(r'(?m)^[ \t]*runtime\s*\(\s*c\s*=\s*this\.character\s*\(\s*\)\s*\)\s*\{', controller_text))
        if len(anchors) != 1:
            raise RuntimeError('Packaged controller runtime anchor missing or ambiguous')
        if re.search(r'(?m)^[ \t]*(?:async\s+)?notify\s*\(', controller_text):
            raise RuntimeError('Packaged controller has its own notify override; manual merge required')
        offset = anchors[0].start()
        controller_text = controller_text[:offset] + '\n' + fragment + '\n' + controller_text[offset:]
        # The reviewed wrapper guards the existing Android start implementation.
        start_pattern = r'(?m)^([ \t]*)async[ \t]+start[ \t]*\('
        if len(re.findall(start_pattern, controller_text)) != 1:
            raise RuntimeError('Packaged adventure start method missing or ambiguous')
        controller_text = re.sub(start_pattern, r'\1async _startAuditedAdventure(', controller_text, count=1)
        controller_target.write_text(controller_text, encoding='utf-8')
    print('Campaign audited day-clock controller bridge installed')

    # Copy reviewed authored prerequisites into the pinned Android assets without
    # replacing unrelated packaged adventure content or changing module identity.
    import json
    audited_events = {
        'hope_reborn_angels_share': ('prerequisites', ('as_event_climax_resolved', 'as_event_resolution')),
        'hope_reborn_campaign': ('prerequisites', ('hr_event_advance_real_estate', 'hr_event_advance_neighborhood', 'hr_event_advance_devils_cut', 'hr_event_advance_hopes_calling', 'hr_event_advance_ripper')),
        'tales_red_drummer_whale': ('conditions', ('dw_event_complete_standard', 'dw_event_complete_takeover')),
        'tales_red_popcorn_kibble': ('prerequisites', ('pfk_event_spotlight',)),
        'tales_red_agents_of_desire': ('prerequisites', ('aod_event_till_death', 'aod_event_charade', 'aod_event_broken_masquerade', 'aod_event_recover_agent')),
        'tales_red_one_red_night': ('conditions', ('orn_event_out_in_light', 'orn_event_bury_past')),
        'tales_red_stitch_to_wear': ('triggerConditions', ('stw_event_return_suits', 'stw_event_sell_suits', 'stw_event_recover_suits')),
        'hope_reborn_devils_cut': ('prerequisites', ('tdc_event_empty', 'tdc_event_full')),
        'tales_red_reaping_reaper': ('triggerConditions', ('rtr_event_stop_broadcast', 'rtr_event_broadcast_succeeds', 'rtr_event_prime_destroyed', 'rtr_event_prime_escaped', 'rtr_event_resolve_success', 'rtr_event_resolve_escape')),
        'tales_red_staying_vigilant': ('triggerConditions', ('sv_event_resolve_nomad_camp', 'sv_event_resolve_lowball', 'sv_event_switch_to_foe', 'sv_event_choose_friend', 'sv_event_choose_foe')),
        'hope_reborn_ripping_ripper': ('prerequisites', ('rr_event_hope_home',)),
        'tales_red_bathed_in_red': ('prerequisites', ('bir_event_save_dave', 'bir_event_save_lilah', 'bir_event_save_both', 'bir_event_save_neither', 'bir_event_resolve_home', 'bir_event_resolve_prickly', 'bir_event_resolve_enemy', 'bir_event_resolve_jail')),
    }
    for module_id, (field, event_ids) in audited_events.items():
        name = module_id + '.json'
        source = here.parent / 'adventure-engine' / 'modules' / name
        targets = list(app.parent.rglob(name))
        if len(targets) != 1:
            raise RuntimeError(f'Expected one packaged adventure {name}, found {len(targets)}')
        target = targets[0]
        reviewed = json.loads(source.read_text(encoding='utf-8'))
        packaged = json.loads(target.read_text(encoding='utf-8'))
        if reviewed.get('id') != module_id or packaged.get('id') != module_id:
            raise RuntimeError(f'Adventure identity mismatch: {name}')
        for event_id in event_ids:
            src = [e for e in reviewed['events'] if e.get('id') == event_id]
            dst = [e for e in packaged['events'] if e.get('id') == event_id]
            if len(src) != 1 or len(dst) != 1 or not isinstance(src[0].get(field), list):
                raise RuntimeError(f'Adventure event mismatch: {name}/{event_id}')
            existing = dst[0].get(field, [])
            if not isinstance(existing, list):
                raise RuntimeError(f'Invalid packaged prerequisite list: {event_id}')
            dst[0][field] = existing + [guard for guard in src[0][field] if guard not in existing]
        if module_id == 'tales_red_reaping_reaper':
            src_clock = [x for x in reviewed['clocks'] if x.get('id') == 'rtr_clock_broadcast']
            dst_clock = [x for x in packaged['clocks'] if x.get('id') == 'rtr_clock_broadcast']
            if len(src_clock) != 1 or len(dst_clock) != 1:
                raise RuntimeError('Broadcast clock identity mismatch')
            src_hook = [x for x in src_clock[0]['onMax'] if x.get('target') == 'rtr_broadcast_succeeded']
            dst_hook = [x for x in dst_clock[0]['onMax'] if x.get('target') == 'rtr_broadcast_succeeded']
            if len(src_hook) != 1 or len(dst_hook) != 1:
                raise RuntimeError('Broadcast clock hook mismatch')
            existing = dst_hook[0].get('conditions', [])
            dst_hook[0]['conditions'] = existing + [g for g in src_hook[0]['conditions'] if g not in existing]
        target.write_text(json.dumps(packaged, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        print(f'Campaign audited event prerequisites copied: {name} ({len(event_ids)} events)')

    # The Angel's Share climax changes location internally; its actual resolution
    # must be emitted in the same authored event, not via an unobserved map arrival.
    angel_name = 'hope_reborn_angels_share.json'
    angel_targets = list(app.parent.rglob(angel_name))
    if len(angel_targets) != 1:
        raise RuntimeError(f'Expected one Angel module, found {len(angel_targets)}')
    angel_target = angel_targets[0]
    angel_reviewed = json.loads((here.parent / 'adventure-engine' / 'modules' / angel_name).read_text(encoding='utf-8'))
    angel_packaged = json.loads(angel_target.read_text(encoding='utf-8'))
    if angel_reviewed.get('id') != 'hope_reborn_angels_share' or angel_packaged.get('id') != 'hope_reborn_angels_share':
        raise RuntimeError('Angel module identity mismatch')
    for field in ('consequences',):
        src = [e for e in angel_reviewed['events'] if e.get('id') == 'as_event_climax_resolved']
        dst = [e for e in angel_packaged['events'] if e.get('id') == 'as_event_climax_resolved']
        if len(src) != 1 or len(dst) != 1:
            raise RuntimeError('Angel climax identity mismatch')
        existing = dst[0].get(field, [])
        dst[0][field] = existing + [x for x in src[0][field] if x not in existing]
    angel_target.write_text(json.dumps(angel_packaged, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print('Campaign audited Angel climax handoff installed')

    # Preserve the authored campaign spine and require all six ordered handoffs.
    spine_name = 'hope_reborn_campaign.json'
    spine_targets = list(app.parent.rglob(spine_name))
    if len(spine_targets) != 1:
        raise RuntimeError(f'Expected one campaign spine, found {len(spine_targets)}')
    spine_target = spine_targets[0]
    reviewed_spine = json.loads((here.parent / 'adventure-engine' / 'modules' / spine_name).read_text(encoding='utf-8'))
    packaged_spine = json.loads(spine_target.read_text(encoding='utf-8'))
    if reviewed_spine.get('id') != 'hope_reborn_campaign' or packaged_spine.get('id') != 'hope_reborn_campaign':
        raise RuntimeError('Campaign spine identity mismatch')
    reviewed_obj = [x for x in reviewed_spine['objectives'] if x.get('id') == 'hr_obj_campaign']
    packaged_obj = [x for x in packaged_spine['objectives'] if x.get('id') == 'hr_obj_campaign']
    if len(reviewed_obj) != 1 or len(packaged_obj) != 1:
        raise RuntimeError('Campaign completion objective mismatch')
    existing = packaged_obj[0].get('successConditions', [])
    packaged_obj[0]['successConditions'] = existing + [g for g in reviewed_obj[0]['successConditions'] if g not in existing]
    spine_target.write_text(json.dumps(packaged_spine, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print('Campaign audited ordered six-mission handoff installed')

    # Legacy Street Stories already contain explicit final resolution flags.
    # Copy only the declared completion contract, retaining all Android module data.
    completion_modules = (
        'tales_red_drummer_whale', 'tales_red_stitch_to_wear',
        'tales_red_reaping_reaper', 'tales_red_staying_vigilant',
        'tales_red_one_red_night',
    )
    for module_id in completion_modules:
        name = module_id + '.json'
        targets = list(app.parent.rglob(name))
        if len(targets) != 1:
            raise RuntimeError(f'Expected one packaged completion module {name}, found {len(targets)}')
        target = targets[0]
        reviewed = json.loads((here.parent / 'adventure-engine' / 'modules' / name).read_text(encoding='utf-8'))
        packaged = json.loads(target.read_text(encoding='utf-8'))
        if packaged.get('id') != module_id or reviewed.get('id') != module_id:
            raise RuntimeError(f'Completion module identity mismatch: {name}')
        contract = reviewed['completionConditions']
        if packaged.get('completionConditions') not in (None, [], contract) or packaged.get('completion'):
            raise RuntimeError(f'Packaged completion contract differs: {name}')
        packaged['completionConditions'] = contract
        target.write_text(json.dumps(packaged, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        print(f'Campaign audited completion contract copied: {name}')

    # 3. Update index.html build version
    idx = app / 'index.html'
    if idx.exists():
        s = idx.read_text(encoding='utf-8')
        s = s.replace('build=4180', 'build=4183').replace('build=4181', 'build=4183')
        idx.write_text(s, encoding='utf-8')
        print('Patched index.html build=4183')

    # 4. Update build.gradle.kts versionCode and versionName
    gradle_file = root / 'app/build.gradle.kts'
    if gradle_file.exists():
        s = gradle_file.read_text(encoding='utf-8')
        s = s.replace('versionCode = 4180', 'versionCode = 4183').replace('versionCode = 4181', 'versionCode = 4183')
        s = s.replace('versionName = "4.1.80"', 'versionName = "4.1.83"').replace('versionName = "4.1.81"', 'versionName = "4.1.83"')
        # Security: never embed a signing key or password in publicly hosted source.
        # Debug builds get an ephemeral Android debug key; upgrade/release signing
        # must be performed with an owner-controlled, rotated signing key.
        gradle_file.write_text(s, encoding='utf-8')
        print('Patched build.gradle.kts to versionCode 4183, versionName 4.1.83')

    # 6. Update androidTest MediaDiceSpeechTest.kt
    test_src = here / 'androidTest/MediaDiceSpeechTest.kt'
    test_dst = root / 'app/src/androidTest/java/com/braseiro/cyberpunkred/MediaDiceSpeechTest.kt'
    if test_src.exists() and test_dst.parent.exists():
        test_dst.write_bytes(test_src.read_bytes())
        print('Updated MediaDiceSpeechTest.kt with 3-cycle persistence tests')

    # 7. Patch packaged web/app/app.js syncHomeMeta observer (matches mobile-r573 fix)
    app_js = app / 'app.js'
    if app_js.exists():
        s = app_js.read_text(encoding='utf-8')
        old_observer = (
            "// Observe only the two source labels; never observe the destination we write.\n"
            "for(const id of ['tableLocation','tableScene']){const el=document.getElementById(id);if(el)new MutationObserver(syncHomeMeta).observe(el,{subtree:true,childList:true,characterData:true});}"
        )
        new_observer = (
            "// Observe the stable scene container, including replacement of either source label.\n"
            "// Ignore all unrelated changes and never react to writes to the destination.\n"
            "const sceneLabelSelector='#tableLocation,#tableScene';\n"
            "const isSceneLabel=node=>node?.nodeType===1&&(node.matches(sceneLabelSelector)||node.querySelector(sceneLabelSelector));\n"
            "const sceneRoot=$('#tab-table');\n"
            "if(sceneRoot)new MutationObserver(records=>{\n"
            " if(records.some(record=>{\n"
            "  const target=record.target.nodeType===1?record.target:record.target.parentElement;\n"
            "  return target?.closest(sceneLabelSelector)||[...record.addedNodes,...record.removedNodes].some(isSceneLabel);\n"
            " }))syncHomeMeta();\n"
            "}).observe(sceneRoot,{subtree:true,childList:true,characterData:true});"
        )
        if old_observer in s:
            app_js.write_text(s.replace(old_observer, new_observer, 1), encoding='utf-8')
            print('Patched web/app/app.js scene resume metadata observer')
        elif 'const sceneLabelSelector=' not in s:
            raise RuntimeError('Expected syncHomeMeta observer pattern not found in web/app/app.js')

    # 8. Patch packaged web/core_bridge/barbara_host_bridge.js to sync stateVersion
    host_bridge = app.parent / 'core_bridge' / 'barbara_host_bridge.js'
    if host_bridge.exists():
        s = host_bridge.read_text(encoding='utf-8')
        old_save = "if(this.host?.characters?.upsert) return this.host.characters.upsert(character.characterId, character, opts);"
        new_save = "if(this.host?.characters?.upsert){const out=await this.host.characters.upsert(character.characterId, character, opts);if(out?.ok === true && out.replayed !== true && Number.isSafeInteger(out.stateVersion) && out.stateVersion > 0 && out.stateVersion >= (Number.isSafeInteger(character.stateVersion) ? character.stateVersion : 0))character.stateVersion=out.stateVersion;return out;}"
        old_mech = "if(this.host?.world?.commitMechanic)return this.host.world.commitMechanic({characterId:character.characterId,mechanic,action,evidence,character});"
        new_mech = "if(this.host?.world?.commitMechanic){const out=await this.host.world.commitMechanic({characterId:character.characterId,mechanic,action,evidence,character});if(out?.ok === true && out.replayed !== true && Number.isSafeInteger(out.stateVersion) && out.stateVersion > 0 && out.stateVersion >= (Number.isSafeInteger(character.stateVersion) ? character.stateVersion : 0))character.stateVersion=out.stateVersion;return out;}"
        old_bind = "if(this.host?.vtt?.bindEntityToken) return this.host.vtt.bindEntityToken(payload);"
        new_bind = "if(this.host?.vtt?.bindEntityToken){if(Number.isSafeInteger(character.stateVersion)&&character.stateVersion>0)payload.stateVersion=character.stateVersion;const out=await this.host.vtt.bindEntityToken(payload);if(out?.ok === true && out.replayed !== true && Number.isSafeInteger(out.stateVersion) && out.stateVersion > 0 && out.stateVersion >= (Number.isSafeInteger(character.stateVersion) ? character.stateVersion : 0))character.stateVersion=out.stateVersion;return out;}"
        for old, new in ((old_save, new_save), (old_mech, new_mech), (old_bind, new_bind)):
            if s.count(old) == 1:
                s = s.replace(old, new, 1)
            elif new not in s:
                raise RuntimeError('Expected stateVersion bridge anchor missing or ambiguous')
        host_bridge.write_text(s, encoding='utf-8')
        print('Patched web/core_bridge/barbara_host_bridge.js stateVersion sync')

    # 9. Patch only the physical renderer/scheduler anchors on the pinned source.
    dice_dir = java / 'dice'
    dice_policy = here.parent / 'r580/native/DiceFramePolicy.java'
    (dice_dir / dice_policy.name).write_bytes(dice_policy.read_bytes())
    dice_patches = [
        ("Dice3DView.java", "private int quality=2; private String qualityMode=\"auto\"; private long lastFrameNs=0; private double frameEmaMs=16; private int frameCount=0;", "private final DiceFramePolicy framePolicy=new DiceFramePolicy(); private int quality=2; private long lastFrameNs=0;"),
        ("Dice3DView.java", "setLayerType(View.LAYER_TYPE_HARDWARE,null);", "setLayerType(View.LAYER_TYPE_NONE,null);"),
        ("Dice3DView.java", "if(lastFrameNs>0){double ms=(now-lastFrameNs)/1e6;frameEmaMs=frameEmaMs*.94+ms*.06;frameCount++;if(\"auto\".equalsIgnoreCase(qualityMode)&&frameCount%45==0){if(frameEmaMs>25&&quality>0)quality--;else if(frameEmaMs<14.5&&quality<2)quality++;}}lastFrameNs=now;", "if(lastFrameNs>0){quality=framePolicy.observeFrame((now-lastFrameNs)/1e6);}lastFrameNs=now;"),
        ("BraseiroDice3DOverlay.java", "TextView heading = text(activity, \"DADOS 3D — CYBERPUNK RED\", 18, Color.rgb(216, 183, 126), true);", "TextView heading = text(activity, \"DADOS 3D — CYBERPUNK RED\", 18, Color.rgb(216, 183, 126), true);\n        heading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);\n        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);"),
        ("BraseiroDice3DOverlay.java", "                double elapsed = Math.min(.055, (now - lastNs[0]) / 1e9);\n                lastNs[0] = now;\n                accumulator[0] += elapsed;\n                int sub = 0;\n                while (accumulator[0] >= PhysicalDiceEngine.FIXED_DT && sub < 8 && !session.isComplete()) {", "                // On a slow renderer, recover bounded fixed steps instead of\n                // slowing the physical clock to 55 ms for every delayed frame.\n                // Limit CPU per frame to keep input and rendering responsive.\n                double elapsed = (now - lastNs[0]) / 1e9;\n                lastNs[0] = now;\n                accumulator[0] = DiceFramePolicy.accumulate(accumulator[0], elapsed);\n                int sub = 0;\n                final long stepDeadline = System.nanoTime() + 10_000_000L;\n                while (accumulator[0] >= PhysicalDiceEngine.FIXED_DT\n                        && sub < DiceFramePolicy.MAX_STEPS_PER_FRAME\n                        && (sub == 0 || System.nanoTime() < stepDeadline)\n                        && !session.isComplete()) {"),
    ]
    for name, old, new in dice_patches:
        target = dice_dir / name
        content = target.read_text(encoding='utf-8')
        if content.count(old) != 1:
            raise RuntimeError(f'Pinned physical dice anchor missing or ambiguous: {name}')
        target.write_text(content.replace(old, new, 1), encoding='utf-8')
    print('Patched adaptive physical dice renderer without changing PhysicsEngine')

    # 10. Keep roster save/token consumer behind the same revision contract.
    roster_patches = [
        (" if(out?.stateVersion)c.stateVersion=out.stateVersion;", " // The bridge applies only valid non-replayed monotonic revisions."),
        ("async function saveCore(){await withRosterTask(async()=>{syncIdentity();await persistCharacter(character);await bridge.bindToken(character);await refreshCharacterRoster();toast('Ficha salva')})}", "async function saveCore(){await withRosterTask(async()=>{syncIdentity();await persistCharacter(character);const binding=await bridge.bindToken(character);if(binding?.ok!==true)throw new Error(binding?.reason||binding?.error||'Ficha salva; não foi possível vincular o token');await refreshCharacterRoster();toast('Ficha salva')})}"),
        ("async function withRosterTask(task){if(rosterBusy)return;rosterBusy=true;try{await bootCharacterReady;await task()}catch(e){toast(e.message);$('#characterManagerStatus').textContent=e.message}finally{rosterBusy=false}}", "async function withRosterTask(task){if(rosterBusy){toast('Aguarde a operação de ficha em andamento');return}rosterBusy=true;const controls=['#newCharacterBtn','#saveCharacterBtn','#characterSelect'].map($).filter(Boolean);for(const control of controls)control.disabled=true;try{await bootCharacterReady;await task()}catch(e){toast(e.message);$('#characterManagerStatus').textContent=e.message}finally{rosterBusy=false;for(const control of controls)control.disabled=false}}"),
    ]
    roster_text = app_js.read_text(encoding='utf-8')
    for old, new in roster_patches:
        if roster_text.count(old) != 1:
            raise RuntimeError('Packaged roster anchor missing or ambiguous')
        roster_text = roster_text.replace(old, new, 1)
    app_js.write_text(roster_text, encoding='utf-8')
    print('Patched token bind CAS and explicit roster operation feedback')

    from spatial_overlay import apply_spatial
    apply_spatial(app)

    from ui_therapy_companion_overlay import apply_ui_therapy_and_companions
    apply_ui_therapy_and_companions(app)

    # Ensure worldPosition & travelMode initialize safely on new/old characters and persist on change
    atlas_js = app / 'atlas.js'
    if atlas_js.exists():
        s = atlas_js.read_text(encoding='utf-8')
        old_travel = "this.travelSelect.onchange=()=>{this.travelMode=this.travelSelect.value;const c=this.getCharacter();if(c?.worldPosition)c.worldPosition.travelMode=this.travelMode;this.renderToken();this.toast(this.travelMode==='vehicle'?'Modo veículo ativado':'Modo a pé ativado');};"
        new_travel = "this.travelSelect.onchange=async()=>{this.travelMode=this.travelSelect.value;const c=this.getCharacter();if(c){if(!c.worldPosition){const p=this.getPosition();c.worldPosition={atlasId:'night-city-2045',x:p.x,y:p.y,mode:'street'};}c.worldPosition.travelMode=this.travelMode;this.renderToken();await this.bridge.saveCharacter?.(c);}else{this.renderToken();}this.toast(this.travelMode==='vehicle'?'Modo veículo ativado':'Modo a pé ativado');};"
        old_render_token = "const d=this.nearestDistrict(p.x,p.y),mode=this.getCharacter()?.worldPosition?.travelMode||this.travelMode;"
        new_render_token = "const ch=this.getCharacter();if(ch&&!ch.worldPosition){ch.worldPosition={atlasId:'night-city-2045',x:p.x,y:p.y,mode:'street',travelMode:this.travelMode||'walk'};}else if(ch?.worldPosition&&!ch.worldPosition.travelMode){ch.worldPosition.travelMode='walk';}const d=this.nearestDistrict(p.x,p.y),mode=ch?.worldPosition?.travelMode||this.travelMode;"
        if old_travel in s:
            s = s.replace(old_travel, new_travel, 1)
        if old_render_token in s:
            s = s.replace(old_render_token, new_render_token, 1)
        atlas_js.write_text(s, encoding='utf-8')
        print('Patched web/app/atlas.js worldPosition & travelMode persistence')

    print('Applied 4.1.83 Cyberpunk RED integrity hardening (unsigned source; owner-managed signing required).')

if __name__ == '__main__':
    apply(sys.argv[1])
