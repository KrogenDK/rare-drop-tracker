# Builds rng_icons.txt: for every catalogue drop, the Skyblock ID and how to draw it.
# Data: Hypixel items API (api.json) + NEU repo item files (fetched into neu/items/ on demand).
import json,sys,re,os,urllib.request,urllib.parse
api_path,cat_path,neu_dir,out_path=sys.argv[1:5]
items=json.load(open(api_path,encoding='utf-8'))['items']
byid={i['id']:i for i in items}
def norm(s):
    s=re.sub('§.','',s).lower().replace("'",'').replace('’','')
    s=re.sub('[^a-z0-9 ]',' ',s); return ' '.join(s.split())
byname={}
for i in items:
    byname.setdefault(norm(i['name']),[]).append(i)
TIERS=['COMMON','UNCOMMON','RARE','EPIC','LEGENDARY','MYTHIC']
PETS={'Flying Fish':'FLYING_FISH','Baby Yeti':'BABY_YETI','Megalodon':'MEGALODON','Scatha':'SCATHA','Bal':'BAL','Enderman':'ENDERMAN',
      'Hound':'HOUND','Squid':'SQUID','Rat':'RAT','Magma Cube':'MAGMA_CUBE','Tarantula':'TARANTULA','Ender Dragon':'ENDER_DRAGON',
      'Golem':'GOLEM','Slug':'SLUG'}
OVERRIDE={'Snake Rune':'SNAKE_RUNE;1','Darkness Within Rune':'DARKNESS_WITHIN_RUNE;1','Couture Rune':'COUTURE_RUNE;1',
  'End Rune':'ENDERSNAKE_RUNE;1','Enchant Rune':'ENCHANT_RUNE;1','Fiery Burst Rune':'FIERY_BURST_RUNE;1',
  'Exceedingly Rare Ender Artifact Upgrader':'EXCEEDINGLY_RARE_ENDER_ARTIFACT_UPGRADER','Void Conqueror Enderman Skin':'PET_SKIN_ENDERMAN_SLAYER',
  'Endstone Idol':'ENDSTONE_IDOL','Recombobulator':'RECOMBOBULATOR_3000','Auto Recombobulator':'AUTO_RECOMBOBULATOR',
  'Spirit Pet':'SPIRIT;4','Guardian Pet':'GUARDIAN;4','Chain of End Times':'CHAIN_END_TIMES','Flawless Gemstone':'FLAWLESS_RUBY_GEM',
  'Aspect of the Dragon':'ASPECT_OF_THE_DRAGON','Green Bandana':'GREEN_BANDANA',
  'Epic Combat EXP Boost':'PET_ITEM_COMBAT_SKILL_BOOST_EPIC','Rare Combat EXP Boost':'PET_ITEM_COMBAT_SKILL_BOOST_RARE'}
FALLBACK={'Ananke Shard':'minecraft:prismarine_shard'}
neu_names=set(open(os.path.join(neu_dir,'names.txt'),encoding='utf-8').read().split('\n'))
def neu(id_):
    p=os.path.join(neu_dir,'items',id_.replace(';','@')+'.json')
    if not os.path.exists(p):
        os.makedirs(os.path.dirname(p),exist_ok=True)
        url='https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master/items/'+urllib.parse.quote(id_)+'.json'
        with urllib.request.urlopen(url) as r: open(p,'wb').write(r.read())
    return json.load(open(p,encoding='utf-8'))
def from_api(i):
    skin=i.get('skin',{}).get('value','') if isinstance(i.get('skin'),dict) else ''
    return dict(official=i['name'],model=i.get('item_model',''),id=i['id'],legacy=(i['material'],i.get('durability',0) or 0),skin=skin,color=i.get('color',''),glint=bool(i.get('glowing')))
def from_neu(id_):
    j=neu(id_); nbt=j.get('nbttag','')
    m=re.search(r'Value:"([^"]+)"',nbt)
    col=re.search(r'color:(\d+)',nbt)
    return dict(official=j.get('displayname',''),id=id_,modern=j['itemid'],damage=j.get('damage',0),skin=m.group(1) if m else '',
                color=str(int(col.group(1))) if col else '',glint='ench:' in nbt,model=(re.search(r'ItemModel:"([^"]+)"',nbt) or [None,''])[1])
rows=[];need=set()
for line in open(cat_path,encoding='utf-8'):
    if not line.strip() or line.startswith('#'): continue
    cat,src,name,rate=line.rstrip('\n').split('|')
    rec=None
    words=name.split()
    if name in OVERRIDE:
        o=OVERRIDE[name]
        rec=from_api(byid[o]) if o in byid else from_neu(o)
    elif name in FALLBACK:
        rec=dict(id='',modern=FALLBACK[name],skin='',color='',glint=False)
    elif norm(name) in byname:
        cands=sorted(byname[norm(name)],key=lambda i:(i['id'].startswith('STARRED_'),len(i['id'])))
        rec=from_api(cands[0])
    elif (words[0].upper() in TIERS and ' '.join(w for w in words[1:] if w!='Pet') in PETS) or name in PETS:
        if name in PETS: base=PETS[name]; t=4
        else: base=PETS[' '.join(w for w in words[1:] if w!='Pet')]; t=TIERS.index(words[0].upper())
        opts=[n for n in neu_names if n.startswith(base+';')]
        best=min(opts,key=lambda n:(abs(int(n.split(';')[1])-t),-int(n.split(';')[1])))
        rec=from_neu(best); rec['id']=''  # pet IDs are matched by the mod's own PET: guesses
    elif re.search(r' \d+$',name):
        rec=dict(id='',modern='minecraft:enchanted_book',skin='',color='',glint=True)
    else:
        print('UNMATCHED',name); continue
    if 'legacy' in rec: need.add(rec['legacy'])
    rows.append((name,rec))
json.dump([[n,r] for n,r in rows],open(out_path,'w',encoding='utf-8'))
LEG={('BAKED_POTATO',0):'baked_potato',('BLAZE_ROD',0):'blaze_rod',('BOOK',0):'book',('BOW',0):'bow',('DIAMOND',0):'diamond',
 ('DIAMOND_PICKAXE',0):'diamond_pickaxe',('DIAMOND_SWORD',0):'diamond_sword',('EMPTY_MAP',0):'map',('FEATHER',0):'feather',('GHAST_TEAR',0):'ghast_tear',
 ('GOLD_HELMET',0):'golden_helmet',('GOLD_NUGGET',0):'gold_nugget',('GRILLED_PORK',0):'cooked_porkchop',('INK_SACK',1):'red_dye',('INK_SACK',10):'lime_dye',
 ('IRON_BARDING',0):'iron_horse_armor',('IRON_SWORD',0):'iron_sword',('LEATHER_BOOTS',0):'leather_boots',('LEATHER_CHESTPLATE',0):'leather_chestplate',
 ('LEATHER_LEGGINGS',0):'leather_leggings',('PAPER',0):'paper',('PAPER',1):'paper',('QUARTZ',0):'quartz',('RAW_FISH',1):'salmon',('RED_ROSE',3):'azure_bluet',
 ('ROTTEN_FLESH',0):'rotten_flesh',('SKULL_ITEM',3):'player_head',('STICK',0):'stick',('STONE_SWORD',0):'stone_sword',('WHEAT',0):'wheat',('WOOL',4):'yellow_wool',
 ('SKULL',3):'player_head',('FEATHER',0):'feather',('PRISMARINE_SHARD',0):'prismarine_shard',('ENCHANTED_BOOK',0):'enchanted_book'}
out=['# Generated: name|skyblock id|minecraft item|glint|leather colour (r,g,b or int)|head texture (base64)|item model|Hypixel name if different',
     '# Sources: Hypixel public items API and the NotEnoughUpdates item repo (MIT).']
for n,r in rows:
    if 'legacy' in r: key=r['legacy']
    else:
        m=r['modern'].split(':')[-1].upper(); key=(m,r.get('damage',0) or 0)
    item=LEG.get(key) or LEG.get((key[0],0))
    if not item: print('NO MAP',n,key); continue
    rid='' if (';' in r['id'] or n in ('Flawless Gemstone',)) else r['id']
    off=re.sub(r'§.','',r.get('official','')).replace('[Lvl {LVL}]','').strip()
    if rid=='' or norm(off)==norm(n) or ';' in r['id']: off=''
    # Not usable as names: a formatting artefact, and a name shared by two rarities.
    if n in ('Void Conqueror Enderman Skin','Epic Combat EXP Boost','Rare Combat EXP Boost'): off=''
    # Any of the twelve flawless gems: matched by ID prefix and a one-word wildcard in the name.
    if n=='Flawless Gemstone': rid,off='FLAWLESS_*','Flawless * Gemstone'
    out.append('|'.join([n,rid,'minecraft:'+item,'1' if r['glint'] else '0',str(r['color']),r['skin'],r.get('model',''),off]))
open(out_path.replace('.json','.txt'),'w',encoding='utf-8',newline=chr(10)).write(chr(10).join(out)+chr(10))
print(len(out)-2,'icons')
