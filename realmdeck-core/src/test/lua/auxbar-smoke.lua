local h=dofile('realmdeck-core/src/test/lua/auxbar-harness.lua')
local class=assert(arg[1], 'Specify DRUID, HUNTER or WARLOCK')
assert(class=='DRUID' or class=='HUNTER' or class=='WARLOCK')
function UnitClass() return class,class end
local cast,forms,hasPet,portrait,missing=nil,2,true,'first',nil
local attacking,autocast,cooling=1,1,true
function GetNumShapeshiftForms() return forms end
function GetShapeshiftFormInfo(i)
  if i==1 then return 'form1','Bear',1,1 end
  return 'form2','Cat',0,nil
end
function CastShapeshiftForm(i) cast=i end
function GetShapeshiftFormCooldown() return 99,5,1 end
function PetHasActionBar() return hasPet end
function SetPortraitTexture(texture,unit)
  assert(texture.kind=='Texture' and unit=='pet', 'expected a native texture for the pet portrait')
  texture.portrait=portrait
end
_G.PET_ATTACK_TEX='attack-icon'
function GetPetActionInfo(i)
  if i==missing then return nil end
  if i==1 then return 'PET_ATTACK',nil,'PET_ATTACK_TEX',1,attacking,0,0 end
  return 'Action '..i,nil,'action'..i,0,0,1,(i==7 and autocast or 0)
end
function CastPetAction(i) cast=i end
function GetPetActionCooldown(i)
  if i==4 and cooling then return 99,5,1 end
  return 0,0,0
end
local function action(icon)
  for _, b in ipairs(h.buttons()) do if b.texture==icon then return b end end
end
local function petPortrait()
  for _, t in ipairs(h.textures) do if t.portrait and t:IsVisible() then return t end end
end
local function editAndBags(button)
  local prev,count=cast,table.getn(h.buttons())
  RealmDeckTouchEditing=true; h.tick()
  assert(table.getn(h.buttons())==count)
  h.click(button); assert(cast==prev)
  RealmDeckTouchEditing=false; h.tick()
  ContainerFrame1:Show(); h.tick(); assert(table.getn(h.buttons())==0 and not petPortrait())
  ContainerFrame1:Hide(); h.tick(); assert(table.getn(h.buttons())==count)
end

local function checkBoundsAvailability(change, eventName, unit, visible)
  local aux=RealmDeckTouchComponents.aux
  local x,y=aux.bounds()
  aux.place(x+20,y+10,1.1); h.tick()
  local bx,by,bw,bh=aux.bounds()
  RealmDeckTouchEditing=true; h.tick()
  change(false); h.signal(eventName,unit)
  assert(table.getn(h.buttons())==0 and not petPortrait())
  assert(aux.bounds()==nil, 'AUX zone must disappear when the control is absent')
  change(true); h.signal(eventName,unit)
  assert(visible())
  local rx,ry,rw,rh=aux.bounds()
  assert(rx==bx and ry==by and rw==bw and rh==bh, 'AUX zone must recover its saved bounds')
  RealmDeckTouchEditing=false; h.tick()
end

h.load(); h.signal('PLAYER_ENTERING_WORLD')
if class=='DRUID' then
  local buttons=h.buttons()
  assert(table.getn(buttons)==2 and h.gold(buttons[1]))
  assert(buttons[1].y==buttons[2].y and buttons[1].x<buttons[2].x, 'forms must remain a row')
  assert(buttons[2].visual.icon.slices[1].r==0.45 and buttons[1].visual._realmDeckCooldownActive)
  assert(buttons[1].w==84 and buttons[1].visual.w==64)
  h.editor(buttons[2].x-buttons[1].x+84,84)
  editAndBags(buttons[1])
  h.click(buttons[1]); assert(cast==1, 'active form must cancel through CastShapeshiftForm')
  checkBoundsAvailability(function(available) forms=available and 2 or 0 end, 'UPDATE_SHAPESHIFT_FORMS', nil,
    function() return table.getn(h.buttons())==2 end)
else
  local p=assert(petPortrait()); assert(p.portrait=='first' and h.near(p:GetWidth(),72) and h.near(p:GetHeight(),72))
  assert(h.gold(assert(action('attack-icon'))) and h.gold(assert(action('action7'))))
  assert(action('action4').visual._realmDeckCooldownActive)
  local cx,cy=p:GetCenter()
  local angles={}
  for i=1,10 do
    local b=assert(action(i==1 and 'attack-icon' or 'action'..i))
    local x,y=b:GetCenter()
    assert(h.near(math.sqrt((x-cx)^2+(y-cy)^2),116) and b.w==66 and b.visual.w==50)
    angles[i]=math.atan2(y-cy,x-cx)
    h.click(b); assert(cast==i)
  end
  local step=angles[2]-angles[1]
  for i=2,10 do
    assert(h.near(math.cos(angles[i]-angles[i-1]),math.cos(step)))
    assert(h.near(math.sin(angles[i]-angles[i-1]),math.sin(step)))
  end
  h.editor(298,298)
  editAndBags(action('action3'))
  portrait='new'; h.signal('UNIT_PORTRAIT_UPDATE','pet'); assert(petPortrait().portrait=='new')
  attacking=0; h.signal('UNIT_FLAGS','pet'); assert(not h.gold(action('attack-icon')))
  cooling=false; h.signal('PET_BAR_UPDATE_COOLDOWN'); assert(not action('action4').visual._realmDeckCooldownActive)
  autocast=0; h.signal('PET_BAR_UPDATE'); assert(not h.gold(action('action7')))
  local x4,y4=action('action4'):GetCenter()
  missing=3; h.signal('PET_BAR_UPDATE'); assert(not action('action3') and action('action4'))
  local newX4,newY4=action('action4'):GetCenter()
  assert(h.near(x4,newX4) and h.near(y4,newY4), 'an empty slot must leave the other buttons in place')
  h.click(action('action4')); assert(cast==4, 'empty slots must not change native cast index')
  checkBoundsAvailability(function(available) hasPet=available end, 'UNIT_PET', 'player',
    function() return action('action10') and petPortrait() end)
end
print(class..': geometry, casts, active rings, cooldowns, events, editor, bags and AUX zone recovery: OK')
