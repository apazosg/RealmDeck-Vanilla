local h=dofile('realmdeck-core/src/test/lua/auxbar-harness.lua')
local locale=arg[1] or 'esES'
function UnitClass() return 'Shaman','SHAMAN' end
function GetLocale() return locale end
BOOKTYPE_SPELL='spell'
RealmDeckForeverTouch=locale=='enUS'
local addon=RealmDeckForeverTouch and 'RealmDeckTouch' or 'RealmDeckVanilla'
local emblem='Interface\\AddOns\\'..addon..'\\AuxTotemEmblem'
local icons='Interface\\Icons\\'
local fire,earth,water,air,other='Spell_Fire_SearingTotem','Spell_Nature_EarthBindTotem',
  'custom_water_icon','SPELL_NATURE_EARTHBIND','Spell_Nature_EarthBindTotem_Custom'
local spells={
  {'Tótem de fuego','Rango 2',fire},
  {'Tótem de fuego','Rango 10',fire},
  {'Tótem de fuego','Rango 3',fire},
  {'Earthbind Totem','',earth},
  {'Healing Stream Totem','',water},
  {'Wind Totem','',air},
  {'Tótem de aire desconocido','',other},
  {'Flametongue Weapon','','Spell_Nature_GuardianWard'},
}
local cast,scans=nil,0
function GetNumSpellTabs() scans=scans+1; return 1 end
function GetSpellTabInfo() return 'Spells','icon',0,table.getn(spells) end
function GetSpellName(i) local s=spells[i]; return s[1],s[2] end
function GetSpellTexture(i) return (spells[i][4] or icons)..spells[i][3] end
function GetSpellCooldown(i,book)
  assert(book==BOOKTYPE_SPELL)
  if i==2 then return 99,5,1 end
  return 0,0,0
end
function CastSpell(i,book) assert(book==BOOKTYPE_SPELL); cast=i end
local function button(texture)
  for _, b in ipairs(h.buttons()) do if b.texture==texture then return b end end
end
local function center()
  for _, b in ipairs(h.buttons()) do
    if b.texture==emblem then return b end
    for _, t in ipairs(h.textures) do
      if t.texture==emblem and (t.parent==b or t.parent==b.visual) then return b end
    end
  end
end
local function choices(icon)
  local found
  for _, b in ipairs(h.buttons()) do
    if b.drag=='LeftButton' and b.texture==icons..icon then
      assert(not found,'duplicate choice for one icon'); found=b
    end
  end
  return assert(found,'missing choice: '..icon)
end
local function ring(c, scale)
  local out={}
  scale=scale or h.scale
  local cx,cy=c:GetCenter()
  local radius=67*scale
  for _, b in ipairs(h.buttons()) do
    local x,y=b:GetCenter()
    if b~=c and h.near(math.sqrt((x-cx)^2+(y-cy)^2),radius) then
      assert(h.near(b.w,66*scale) and h.near(b.visual.w,50*scale))
      table.insert(out,b)
    end
  end
  if table.getn(out)==6 then
    local chord
    for i=1,6 do
      local nextIndex=i+1; if nextIndex>6 then nextIndex=1 end
      local x1,y1=out[i]:GetCenter(); local x2,y2=out[nextIndex]:GetCenter()
      local gap=math.sqrt((x1-x2)^2+(y1-y2)^2)
      assert(gap>=56*scale-0.02 and gap<=radius+0.02, 'totem neighbors must be bounded, including wrap')
      if chord then assert(h.near(gap,chord), 'totem ring spacing must be uniform') else chord=gap end
    end
  end
  assert(radius/scale<86, 'compact totem ring must be smaller than the legacy radius')
  return out
end
local function labels(radius, above, forgottenEarth)
  local expected=locale=='enUS' and {'FIRE','EARTH','WATER','AIR','OTHER'} or {'FUEGO','TIERRA','AGUA','AIRE','OTROS'}
  local headers={}
  for _, t in ipairs(h.fonts) do
    if t:IsVisible() and t.text then headers[string.upper(t.text)]=t end
  end
  local cx,cy=center():GetCenter()
  for i, icon in ipairs({fire,earth,water,air,other}) do
    if not (forgottenEarth and icon==earth) then
      local choice=choices(icon)
      local x,y=choice:GetCenter()
      local headerX,headerY=assert(headers[expected[i]], 'missing group: '..expected[i]):GetCenter()
      assert(h.near(y,headerY) and headerX<x, 'group label must sit beside its row')
      assert(headerX>=0 and headerX<=1440 and headerY>=0 and headerY<=664, 'group label must be on-screen')
      assert(y-choice.h/2>=0 and y+choice.h/2<=664 and x-choice.w/2>=0 and x+choice.w/2<=1440,
        'selector choice is off-screen: '..icon)
      assert(math.sqrt((x-cx)^2+(y-cy)^2)<430, 'selector must sit next to the wheel')
    end
  end
end

h.load(); h.tick(); assert(scans==0, 'spellbook must not be scanned before a scan event')
h.signal('PLAYER_ENTERING_WORLD')
local c=assert(center(),'initial emblem is missing')
assert(table.getn(h.buttons())==1 and not (RealmDeckTouchLayout and RealmDeckTouchLayout.totems))
assert(h.near(c.visual.w,72*h.scale) and h.near(c.w,72*h.scale))
RealmDeckTouchEditing=true; h.tick(); h.editor(200,200)
h.click(c); assert(table.getn(h.buttons())==1, 'editor must not open the selector')
RealmDeckTouchEditing=false; h.tick()
h.click(c); h.defaults(c); labels(100*h.scale)
local slots=ring(c); assert(table.getn(slots)==6 and table.getn(h.buttons())==12)
local first,second,third,fourth=slots[1],slots[2],slots[3],slots[4]
local a,b=choices(water):GetCenter(); h.cursor(a,b); h.run(choices(water),'OnDragStart')
ContainerFrame1:Show(); h.tick(); assert(table.getn(h.buttons())==0)
for _, label in ipairs(h.fonts) do assert(not label:IsVisible() or not label.text, 'groups must hide with bags') end
ContainerFrame1:Hide(); h.tick(); assert(table.getn(h.buttons())==1)
h.click(c)
local function drag(choice,x,y)
  local a,b=choice:GetCenter(); h.cursor(a,b); h.run(choice,'OnDragStart')
  h.cursor(x,y); h.tick()
  local ghost
  for _, image in ipairs(h.textures) do
    if image:IsVisible() and image.texture==choice.texture then
      local gx,gy=image.parent:GetCenter()
      if h.near(gx,x) and h.near(gy,y) then ghost=image; break end
    end
  end
  assert(ghost,'drag icon must follow cursor at effective UI scale')
  -- Round.lua clamps unsized slices to 1x1; check their actual geometry, not just visibility.
  for _, slice in ipairs(ghost.parent.icon.slices) do
    assert(slice:IsVisible() and slice:GetWidth()>1 and slice:GetHeight()>1, 'drag icon slices must have visible dimensions')
  end
  h.run(choice,'OnDragStop'); h.tick(); assert(not ghost:IsVisible())
end
h.click(choices(fire)); assert(h.gold(choices(fire)))
h.click(first); assert(first.texture==icons..fire and cast==nil)
drag(choices(earth),second:GetCenter()); assert(second.texture==icons..earth and cast==nil)
h.click(choices(air)); h.click(third)
h.click(choices(other)); h.click(fourth)
local saved=assert(RealmDeckTouchLayout.totems)
local function has(icon)
  for _, texture in pairs(saved) do if texture==icons..icon then return true end end
end
assert(has(fire) and has(earth) and has(air) and has(other))
drag(choices(water),15,15); assert(not has(water))
h.click(fourth); assert(not has(other) and fourth.texture~=icons..other and cast==nil)
h.click(c); assert(table.getn(h.buttons())==4 and not fourth:IsVisible())
h.click(first); assert(cast==2 and first.visual._realmDeckCooldownActive)
h.click(second); assert(cast==4, 'EarthBindTotem must not resolve to EarthBind')
h.click(third); assert(cast==6, 'EarthBind must not resolve to EarthBindTotem')
table.insert(spells,{'Tótem de fuego','Rango 11',fire,'Interface\\OtherIcons\\'})
local before=scans
h.signal('PET_BAR_UPDATE'); h.click(first); assert(cast==2 and scans==before)
h.signal('SPELLS_CHANGED'); h.click(first); assert(cast==9 and scans==before+1)
spells[4]={'Unrelated spell','','OtherIcon'}
h.signal('SPELLS_CHANGED'); h.click(second)
assert(cast==9 and second:IsVisible() and second.visual.icon.slices[1].r<1 and has(earth))
RealmDeckTouchEditing=true; h.tick()
h.click(third); assert(cast==9 and third:IsVisible())
RealmDeckTouchEditing=false; h.tick()
ContainerFrame1:Show(); h.tick(); assert(table.getn(h.buttons())==0)
ContainerFrame1:Hide(); h.tick(); assert(table.getn(h.buttons())==4)

-- Simulate login with the saved variables but fresh frames and spellbook cache.
RealmDeckTouchLayout.aux={1230,465,1.25}
h.frames,h.textures,h.fonts={},{},{}
h.load(); h.signal('PLAYER_ENTERING_WORLD')
local x,y,w,height=RealmDeckTouchComponents.aux.bounds()
assert(x==1230 and y==465 and h.near(w,250) and h.near(height,250))
local cx,cy=assert(center()):GetCenter(); assert(h.near(cx,1230) and h.near(cy,664-465))
assert(table.getn(h.buttons())==4 and RealmDeckTouchLayout.totems==saved)
local fireSlot=assert(button(icons..fire))
local fx,fy=fireSlot:GetCenter()
assert(h.near(math.sqrt((fx-cx)^2+(fy-cy)^2),67*1.25) and h.near(fireSlot.w,66*1.25))
assert(fx-fireSlot.w/2>=0 and fx+fireSlot.w/2<=1440 and fy-fireSlot.w/2>=0 and fy+fireSlot.w/2<=664,
  'scaled saved totem slot must not clip')
cast=nil; h.click(assert(button(icons..earth))); assert(cast==nil)
h.click(fireSlot); assert(cast==9)
h.click(center()); labels(125,true,true)
drag(choices(water),fireSlot:GetCenter()); assert(fireSlot.texture==icons..water and cast==9)
h.click(center()); assert(table.getn(h.buttons())==4 and has(water))
assert(RealmDeckTouchLayout.aux[1]==1230 and RealmDeckTouchLayout.aux[2]==465 and RealmDeckTouchLayout.aux[3]==1.25)

-- A choice already selected must use the current book when it is assigned.
h.click(center()); h.click(choices(water))
table.insert(spells,{'Healing Stream Totem','Rank 2',water})
h.signal('SPELLS_CHANGED'); h.click(fireSlot); h.click(center())
cast=nil; h.click(fireSlot); assert(cast==10, 'pending tap must resolve to the new rank')

h.click(center())
local dragged=choices(other)
h.cursor(dragged:GetCenter()); h.run(dragged,'OnDragStart')
spells[7]={'Unrelated spell','','OtherIcon'}
h.signal('SPELLS_CHANGED')
h.cursor(fireSlot:GetCenter()); h.run(dragged,'OnDragStop'); h.tick(); h.click(center())
assert(fireSlot.texture==icons..water and not has(other), 'forgotten drag must not overwrite an assignment')
cast=nil; h.click(fireSlot); assert(cast==10)

-- Six saved assignments must occupy six uniformly spaced compact positions.
saved[4],saved[5],saved[6]=icons..fire,icons..fire,icons..earth
h.signal('SPELLS_CHANGED'); h.tick()
local six=ring(assert(center()),1.25); assert(table.getn(six)==6, 'all six totem slots must be visible')
assert(table.getn(h.buttons())==7, 'closed wheel must show only its center and six assigned totems')
for _, slot in ipairs(six) do
  local sx,sy=slot:GetCenter()
  assert(sx-slot.w/2>=0 and sx+slot.w/2<=1440 and sy-slot.w/2>=0 and sy+slot.w/2<=664,
    'scaled saved totem slot must not clip')
end
RealmDeckTouchComponents.aux.place(1,663,1.25); h.tick()
local edgeX,edgeY=assert(center()):GetCenter()
assert(h.near(edgeX,125) and h.near(edgeY,125), 'scaled saved wheel must clamp away from screen edges')
assert(RealmDeckTouchLayout.aux[1]==1 and RealmDeckTouchLayout.aux[2]==663)
assert(table.getn(h.buttons())==7 and table.getn(ring(center(),1.25))==6)
print('SHAMAN '..locale..': emblem, groups, tap, drag, exact resolution, ranks, persistence, editor, bags, lower edge and pending spellbook changes: OK')
