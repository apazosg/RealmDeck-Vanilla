local h=dofile('realmdeck-core/src/test/lua/auxbar-harness.lua')
local class=assert(arg[1], 'Specify DRUID, HUNTER or WARLOCK')
assert(class=='DRUID' or class=='HUNTER' or class=='WARLOCK')
function UnitClass() return class,class end
local cast,forms,hasPet,portrait,missing=nil,2,true,'first',nil
local activeForm=1
local attacking,autocast,cooling=1,1,true
local activeCount=10
function GetNumShapeshiftForms() return forms end
function GetShapeshiftFormInfo(i)
  if i==1 then return 'form1','Bear',activeForm==1 and 1 or 0,1 end
  return 'form2','Cat',activeForm==2 and 1 or 0,nil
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
  if i>activeCount or i==missing then return nil end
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
local function checkPetRing(n, hole)
  local p=assert(petPortrait()); local cx,cy=p:GetCenter()
  local radius=(n==1 and 67 or math.max(67,56/(2*math.sin(math.pi/n))))*h.scale
  local points={}
  assert(table.getn(h.buttons())==n+1, 'only populated pet actions should be visible')
  local native=0
  for i=1,n do
    native=native+1; if native==hole then native=native+1 end
    local b=assert(action(native==1 and 'attack-icon' or 'action'..native), 'native pet slot is missing')
    local x,y=b:GetCenter(); points[i]={x,y}
    assert(h.near(math.sqrt((x-cx)^2+(y-cy)^2),radius), 'pet ring must use compact radius')
  end
  if n>1 then
    local chord
    for i=1,n do
      local j=i+1; if j>n then j=1 end
      local dx,dy=points[i][1]-points[j][1],points[i][2]-points[j][2]
      local gap=math.sqrt(dx*dx+dy*dy)
      assert(gap>=56*h.scale-0.02 and gap<=2*radius*math.sin(math.pi/n)+0.02, 'pet neighbor gap must be bounded, including wrap')
      if chord then assert(h.near(gap,chord), 'pet ring spacing must be uniform') else chord=gap end
    end
  end
  assert(radius<116*h.scale, 'compact pet ring must be smaller than the legacy radius')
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
  assert(table.getn(buttons)==3)
  local center,formsByTexture=nil,{}
  for _, b in ipairs(buttons) do
    if b.mouse==false and not b:GetScript('OnClick') then center=b
    elseif b.texture=='form1' or b.texture=='form2' then formsByTexture[b.texture]=b end
  end
  center=assert(center, 'forms require a decorative, non-interactive center Button')
  local first,second=assert(formsByTexture.form1),assert(formsByTexture.form2)
  h.defaults(center)
  local cx,cy=center:GetCenter()
  local radius=67*h.scale
  for _, b in ipairs({first,second}) do
    local x,y=b:GetCenter()
    assert(h.near(math.sqrt((x-cx)^2+(y-cy)^2),radius), 'forms must use the compact radial wheel')
    assert(h.near(b.w,66*h.scale) and h.near(b.visual.w,50*h.scale))
  end
  local x1,y1=first:GetCenter(); local x2,y2=second:GetCenter()
  assert(h.near(math.sqrt((x1-x2)^2+(y1-y2)^2),2*radius), 'form slots must be evenly opposed')
  assert(h.near(center.w,72*h.scale) and h.near(center.visual.w,72*h.scale))
  assert(center.texture=='form1' and first.texture=='form1' and second.texture=='form2')
  assert(h.gold(first) and second.visual.icon.slices[1].r==0.45 and first.visual._realmDeckCooldownActive)
  h.editor(200,200)
  editAndBags(first)
  h.click(first); assert(cast==1, 'active form must cancel through CastShapeshiftForm')
  activeForm=2; h.signal('UPDATE_SHAPESHIFT_FORMS')
  assert(center.texture=='form2' and h.gold(second) and not h.gold(first))
  activeForm=0; h.signal('UPDATE_SHAPESHIFT_FORMS')
  assert(center.texture=='Interface\\Icons\\Ability_Druid_Rake')
  checkBoundsAvailability(function(available) forms=available and 2 or 0 end, 'UPDATE_SHAPESHIFT_FORMS', nil,
    function() return table.getn(h.buttons())==3 end)
else
  local p=assert(petPortrait()); assert(p.portrait=='first' and h.near(p:GetWidth(),72*h.scale) and h.near(p:GetHeight(),72*h.scale))
  h.defaults(p)
  assert(h.gold(assert(action('attack-icon'))) and h.gold(assert(action('action7'))))
  assert(action('action4').visual._realmDeckCooldownActive)
  for i=1,10 do
    local b=assert(action(i==1 and 'attack-icon' or 'action'..i))
    assert(h.near(b.w,66*h.scale) and h.near(b.visual.w,50*h.scale))
    h.click(b); assert(cast==i)
  end
  for n=1,10 do activeCount=n; h.signal('PET_BAR_UPDATE'); checkPetRing(n) end
  local aux=RealmDeckTouchComponents.aux
  aux.place(700,332,1.1); h.tick()
  local ax,ay,aw,ah=aux.bounds()
  local petRadius=math.max(67,56/(2*math.sin(math.pi/10)))
  assert(ax==700 and ay==332 and h.near(aw,2*(petRadius+33)*1.1) and h.near(ah,2*(petRadius+33)*1.1), 'saved AUX scale must match compact pet bounds')
  for _, b in ipairs(h.buttons()) do
    local x,y=b:GetCenter()
    assert(x-b.w/2>=0 and x+b.w/2<=1440 and y-b.h/2>=0 and y+b.h/2<=664, 'scaled saved pet action must not clip')
  end
  aux.restore(); h.tick()
  activeCount=8; missing=4; h.signal('PET_BAR_UPDATE')
  checkPetRing(7,4)
  local beforeX,beforeY=action('action5'):GetCenter()
  h.click(action('action5')); assert(cast==5, 'compacted actions must retain their native slot')
  missing=nil; activeCount=10; h.signal('PET_BAR_UPDATE')
  local afterX,afterY=action('action5'):GetCenter()
  assert(not (h.near(beforeX,afterX) and h.near(beforeY,afterY)), 'an interior hole must compact later visible actions')
  h.editor(2*(petRadius+33),2*(petRadius+33))
  editAndBags(action('action3'))
  portrait='new'; h.signal('UNIT_PORTRAIT_UPDATE','pet'); assert(petPortrait().portrait=='new')
  attacking=0; h.signal('UNIT_FLAGS','pet'); assert(not h.gold(action('attack-icon')))
  cooling=false; h.signal('PET_BAR_UPDATE_COOLDOWN'); assert(not action('action4').visual._realmDeckCooldownActive)
  autocast=0; h.signal('PET_BAR_UPDATE'); assert(not h.gold(action('action7')))
  local x4,y4=action('action4'):GetCenter()
  missing=3; h.signal('PET_BAR_UPDATE'); assert(not action('action3') and action('action4'))
  local newX4,newY4=action('action4'):GetCenter()
  assert(not (h.near(x4,newX4) and h.near(y4,newY4)), 'an empty native slot must compact later visible actions')
  h.click(action('action4')); assert(cast==4, 'empty slots must not change native cast index')
  checkBoundsAvailability(function(available) hasPet=available end, 'UNIT_PET', 'player',
    function() return action('action10') and petPortrait() end)
end
print(class..': geometry, casts, active rings, cooldowns, events, editor, bags and AUX zone recovery: OK')
