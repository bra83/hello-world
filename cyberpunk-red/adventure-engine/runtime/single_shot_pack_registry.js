/* Cyberpunk RED Single Shot Pack v1.1 — deterministic source registry.
 * Reusable character/NET content, not an authored adventure.
 * Never fabricate missing names, stats, floors, DVs, ICE or nodes.
 */
const freeze=x=>Object.freeze(x);
const freezeRows=rows=>freeze(rows.map(x=>freeze(x)));
export const SINGLE_SHOT_PACK_VERSION=2;
export const SINGLE_SHOT_PACK_SOURCE=freeze({id:'single_shot_pack_v1_1',title:'Cyberpunk RED Single Shot Pack v1.1',kind:'SOURCE_PACK',adventure:false,expectedPregens:10,expectedNetArchitectures:6,authority:'SOURCE_BOUND_ONLY',pregenGeneration:'STREETRAT',pregenNpcTier:'LIEUTENANT'});

export const SINGLE_SHOT_PREGEN_SLOTS=freezeRows(Array.from({length:10},(_,i)=>({id:`ssp_pregen_${String(i+1).padStart(2,'0')}`,ordinal:i+1,kind:'PREGENERATED_CHARACTER',sourceBound:true,promoted:false})));
export const SINGLE_SHOT_NET_SLOTS=freezeRows(Array.from({length:6},(_,i)=>({id:`ssp_net_${String(i+1).padStart(2,'0')}`,ordinal:i+1,kind:'NET_ARCHITECTURE',sourceBound:true,promoted:false})));

export function promoteSingleShotRecord(slot,payload={}){
 if(!slot||slot.sourceBound!==true)throw new Error('invalid Single Shot source slot');
 if(['invented','projected','generated'].some(k=>payload[k]===true))throw new Error('Single Shot canonical promotion cannot use invented/projected/generated data');
 if(!payload.sourceRef)throw new Error('sourceRef required for canonical promotion');
 return freeze({...slot,...payload,promoted:true,canonical:true,sourceBound:true});
}

// Names and top-level architecture facts below are transcribed from the canonical v1.1 source.
// Floor graphs are intentionally NOT inferred here; only source-verified facts are promoted.
const net=(i,p)=>promoteSingleShotRecord(SINGLE_SHOT_NET_SLOTS[i-1],p);
export const SINGLE_SHOT_NET_ARCHITECTURES=freezeRows([
 net(1,{sourceRef:'Single Shot Pack v1.1:p24',name:'Conapt Security',demons:freeze(['Imp']),floorCount:3,verifiedFacts:freeze(['Password DV6','Black ICE: Wisp','Control Node: Ground Drone'])}),
 net(2,{sourceRef:'Single Shot Pack v1.1:p24',name:'Starter Drone Rig',demons:freeze(['Imp']),floorCount:3,verifiedFacts:freeze(['Password DV6','Control Node: Mini Air Drone','Black ICE: Raven'])}),
 net(3,{sourceRef:'Single Shot Pack v1.1:p25',name:'Oasis Security',demons:freeze(['Imp']),floorCount:5,verifiedFacts:freeze(['Password DV6','Control Node DV8 x2','Password DV8'])}),
 net(4,{sourceRef:'Single Shot Pack v1.1:p26',name:'Clinic Security',demons:freeze(['Imp']),floorCount:6,verifiedFacts:freeze(['Password DV6 x2','Control Node DV6','File DV6'])}),
 net(5,{sourceRef:'Single Shot Pack v1.1:p27',name:'Small Corp Facility',demons:freeze(['Imp','Efreet']),floorCount:10,verifiedFacts:freeze(['Password DV8','File DV8','Black ICE: Raven','Branch 1a-3a: Password DV8, Hellhound, Control Node Cleaning Drones DV6','Branch 1b-4b: Password DV10, Kraken, Cameras DV10, Large Air Drone DV10'])}),
 net(6,{sourceRef:'Single Shot Pack v1.1:p28',name:'Vault',demons:freeze(['Balron']),floorCount:9,verifiedFacts:freeze(['Password DV10','File DV6','Control Node DV8','Control Node DV10 x2','File DV10','File DV12','Black ICE: Hellhound x2','Black ICE: Killer','Black ICE: Scorpion'])})
]);

const node=(id,floor,kind,dv,label,extra={})=>freeze({id,floor,kind,dv,label,sourceBound:true,...extra});
export const SINGLE_SHOT_NET_TOPOLOGIES=freeze({
 ssp_net_arch_01:freeze({
  id:'ssp_net_arch_01',registryId:'ssp_net_01',name:'Conapt Security',sourceRef:'Single Shot Pack v1.1:p24',
  accessPoint:'f1',roots:freeze(['f3']),demons:freeze(['Imp']),graphComplete:true,
  nodes:freezeRows([
   node('f1','1','password',6,'Password'),
   node('f2','2','black_ice',null,'Black ICE: Wisp',{ice:freeze(['wisp'])}),
   node('f3','3','control_node',6,'Control Node: Ground Drone',{root:true})
  ]),
  edges:freezeRows([freeze(['f1','f2']),freeze(['f2','f3'])])
 }),
 ssp_net_arch_02:freeze({
  id:'ssp_net_arch_02',registryId:'ssp_net_02',name:'Starter Drone Rig',sourceRef:'Single Shot Pack v1.1:p24',
  accessPoint:'f1',roots:freeze(['f3']),demons:freeze(['Imp']),graphComplete:true,
  nodes:freezeRows([
   node('f1','1','password',6,'Password'),
   node('f2','2','black_ice',null,'Black ICE: Raven',{ice:freeze(['raven'])}),
   node('f3','3','control_node',6,'Control Node: Mini Air Drone',{root:true})
  ]),
  edges:freezeRows([freeze(['f1','f2']),freeze(['f2','f3'])])
 }),
 ssp_net_arch_03:freeze({
  id:'ssp_net_arch_03',registryId:'ssp_net_03',name:'Oasis Security',sourceRef:'Single Shot Pack v1.1:p25',
  accessPoint:'f1',roots:freeze(['f5']),demons:freeze(['Imp']),graphComplete:true,
  nodes:freezeRows([
   node('f1','1','password',6,'Password'),
   node('f2','2','control_node',8,'Control Node: Observation Cameras (1 inside, 1 outside)'),
   node('f3','3','password',8,'Password'),
   node('f4','4','black_ice',null,'Black ICE: Hellhound',{ice:freeze(['hellhound'])}),
   node('f5','5','control_node',8,'Control Node: Automated Turret (located inside store)',{root:true})
  ]),
  edges:freezeRows([freeze(['f1','f2']),freeze(['f2','f3']),freeze(['f3','f4']),freeze(['f4','f5'])])
 }),
 ssp_net_arch_04:freeze({
  id:'ssp_net_arch_04',registryId:'ssp_net_04',name:'Clinic Security',sourceRef:'Single Shot Pack v1.1:p26',
  accessPoint:'f1',roots:freeze(['f6']),demons:freeze(['Imp']),graphComplete:true,
  nodes:freezeRows([
   node('f1','1','password',6,'Password'),
   node('f2','2','control_node',6,'Control Node: Observation Cameras (1 outside, 1 inside elevator)'),
   node('f3','3','file',6,'File: Appointment schedule or similar data'),
   node('f4','4','password',6,'Password'),
   node('f5','5','black_ice',null,'Black ICE: Wisp',{ice:freeze(['wisp'])}),
   node('f6','6','control_node',8,'Control Node: Sleep Gas Elevator (located inside elevator)',{root:true})
  ]),
  edges:freezeRows([freeze(['f1','f2']),freeze(['f2','f3']),freeze(['f3','f4']),freeze(['f4','f5']),freeze(['f5','f6'])])
 }),
 ssp_net_arch_05:freeze({
  id:'ssp_net_arch_05',registryId:'ssp_net_05',name:'Small Corp Facility',sourceRef:'Single Shot Pack v1.1:p27',
  accessPoint:'f1',roots:freeze(['f3a','f4b']),demons:freeze(['Imp','Efreet']),graphComplete:true,
  nodes:freezeRows([
   node('f1','1','password',8,'Password'),
   node('f2','2','file',8,'File: Appointment schedule or similar data'),
   node('f3','3','black_ice',8,'Black ICE: Raven',{ice:freeze(['raven'])}),
   node('f1a','1a','password',8,'Password'),
   node('f2a','2a','black_ice',null,'Black ICE: Hellhound',{ice:freeze(['hellhound'])}),
   node('f3a','3a','control_node',6,'Control Node: Cleaning Drones',{root:true}),
   node('f1b','1b','password',10,'Password'),
   node('f2b','2b','black_ice',null,'Black ICE: Kraken',{ice:freeze(['kraken'])}),
   node('f3b','3b','control_node',10,'Control Node: Cameras (1/floor)'),
   node('f4b','4b','control_node',10,'Control Node: Large Air Drone',{root:true})
  ]),
  edges:freezeRows([
   freeze(['f1','f2']),freeze(['f2','f3']),
   freeze(['f3','f1a']),freeze(['f1a','f2a']),freeze(['f2a','f3a']),
   freeze(['f3','f1b']),freeze(['f1b','f2b']),freeze(['f2b','f3b']),freeze(['f3b','f4b'])
  ])
 }),
 ssp_net_arch_06:freeze({
  id:'ssp_net_arch_06',registryId:'ssp_net_06',name:'Vault',sourceRef:'Single Shot Pack v1.1:p28',
  accessPoint:'f1',roots:freeze(['f9']),demons:freeze(['Balron']),graphComplete:true,
  nodes:freezeRows([
   node('f1','1','password',10,'Password'),
   node('f2','2','file',6,'File: Vault content manifest'),
   node('f3','3','control_node',8,'Control Node: Observation Cameras (1 outside vault, 1 inside vault)'),
   node('f4','4','black_ice',null,'Black ICE: Hellhound•Killer',{ice:freeze(['hellhound','killer'])}),
   node('f5','5','control_node',10,'Control Node: Vault Door'),
   node('f6','6','control_node',10,'Control Node: Automated Blood Swarm (located inside vault)'),
   node('f7','7','black_ice',null,'Black ICE: Hellhound•Scorpion',{ice:freeze(['hellhound','scorpion'])}),
   node('f8','8','file',10,'File: Sensitive Data'),
   node('f9','9','file',12,'File: Very Sensitive Data',{root:true})
  ]),
  edges:freezeRows([
   freeze(['f1','f2']),freeze(['f2','f3']),freeze(['f3','f4']),freeze(['f4','f5']),
   freeze(['f5','f6']),freeze(['f6','f7']),freeze(['f7','f8']),freeze(['f8','f9'])
  ])
 })
});

export function validateSingleShotPackRegistry(){
 const errors=[];
 if(SINGLE_SHOT_PREGEN_SLOTS.length!==10)errors.push('expected exactly 10 pregens');
 if(SINGLE_SHOT_NET_SLOTS.length!==6)errors.push('expected exactly 6 NET Architectures');
 const ids=[...SINGLE_SHOT_PREGEN_SLOTS,...SINGLE_SHOT_NET_SLOTS].map(x=>x.id);
 if(new Set(ids).size!==ids.length)errors.push('duplicate registry id');
 if([...SINGLE_SHOT_PREGEN_SLOTS,...SINGLE_SHOT_NET_SLOTS].some(x=>x.sourceBound!==true))errors.push('unbound source row');
 if(SINGLE_SHOT_NET_ARCHITECTURES.length!==6)errors.push('expected six promoted NET Architectures');
 if(SINGLE_SHOT_NET_ARCHITECTURES.some(x=>!x.promoted||!x.canonical||!x.sourceRef))errors.push('NET Architecture missing provenance');
 return freeze({ok:errors.length===0,errors:freeze(errors)});
}

export function buildSingleShotAiContext({pregens=[],netArchitectures=SINGLE_SHOT_NET_ARCHITECTURES}={}){
 const safePregens=pregens.filter(x=>x?.promoted===true&&x?.sourceBound===true);
 const safeNets=netArchitectures.filter(x=>x?.promoted===true&&x?.sourceBound===true);
 return freeze({source:SINGLE_SHOT_PACK_SOURCE.id,readOnly:true,adventure:false,pregens:freeze([...safePregens]),netArchitectures:freeze([...safeNets]),forbidden:freeze(['mutate_state','invent_character_stats','invent_net_floor','invent_dv','invent_black_ice','force_scene','decide_player_choices','fabricate_rolls'])});
}
