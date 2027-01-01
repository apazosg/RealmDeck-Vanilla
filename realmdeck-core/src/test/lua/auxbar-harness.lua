-- Run the smokes from the repository root with Lua 5.0.
local harness = { frames = {}, textures = {}, fonts = {} }
local function frame(kind, parent)
  local f = { kind=kind, parent=parent, scripts={}, events={}, w=0, h=0, shown=true, alpha=1 }
  local noop = function() end
  for _, name in ipairs({'ClearAllPoints','SetFrameStrata','SetFrameLevel','RegisterForClicks',
      'SetTexCoord','SetFont','SetTextColor','SetJustifyH'}) do f[name]=noop end
  function f:SetWidth(v) self.w=v end
  function f:SetHeight(v) self.h=v end
  function f:SetAllPoints(target) self.allPoints=target or self.parent end
  function f:GetWidth() if self.allPoints then return self.allPoints:GetWidth() end; return self.w end
  function f:GetHeight() if self.allPoints then return self.allPoints:GetHeight() end; return self.h end
  function f:GetEffectiveScale() return 0.75 end
  function f:GetFrameLevel() return 1 end
  function f:SetPoint(a,b,c,x,y) self.anchor,self.relative,self.relativeAnchor,self.x,self.y=a,b,c,x,y end
  function f:SetScript(name,script) self.scripts[name]=script end
  function f:GetScript(name) return self.scripts[name] end
  function f:RegisterEvent(name) self.events[name]=true end
  function f:RegisterForDrag(button) self.drag=button end
  function f:CreateTexture()
    local t=frame('Texture',self); table.insert(harness.textures,t); return t
  end
  function f:CreateFontString()
    local t=frame('Font',self); table.insert(harness.fonts,t); return t
  end
  function f:SetTexture(v) self.texture=v end
  function f:SetVertexColor(r,g,b) self.r,self.g,self.b=r,g,b end
  function f:SetText(s) self.text=s end
  function f:SetAlpha(a) self.alpha=a end
  function f:EnableMouse(v) self.mouse=v end
  function f:Hide() self.shown=false end
  function f:Show() self.shown=true end
  function f:IsShown() return self.shown end
  function f:IsVisible() return self.shown and (not self.parent or self.parent:IsVisible()) end
  function f:GetCenter()
    if self.allPoints then return self.allPoints:GetCenter() end
    if not self.relative then return self.w/2,self.h/2 end
    local x,y=self.relative:GetCenter()
    if self.relativeAnchor=='BOTTOMLEFT' then x,y=x-self.relative.w/2,y-self.relative.h/2 end
    if self.relativeAnchor=='TOPLEFT' then x,y=x-self.relative.w/2,y+self.relative.h/2 end
    if self.anchor=='TOPLEFT' then return x+(self.x or 0)+self.w/2,y+(self.y or 0)-self.h/2 end
    return x+(self.x or 0),y+(self.y or 0)
  end
  return f
end

UIParent=frame('Root'); UIParent.w,UIParent.h=1440,664
ContainerFrame1=frame('Bag'); ContainerFrame1:Hide()
function CreateFrame(kind,name,parent)
  local f=frame(kind,parent); table.insert(harness.frames,f); return f
end
function getglobal(k) return _G[k] end
function GetTime() return 100 end
local cursorX,cursorY=0,0
function GetCursorPosition() return cursorX,cursorY end
function harness.cursor(x,y)
  local scale=UIParent:GetEffectiveScale()
  cursorX,cursorY=x*scale,y*scale
end

local root='realmdeck-core/src/main/assets/touch/'
dofile(root..'Round.lua')
function harness.load() dofile(root..'RealmDeckAux.lua') end
function harness.run(f,script,a)
  local oldThis,oldArg=this,arg1
  this,arg1=f,a
  f.scripts[script]()
  this,arg1=oldThis,oldArg
end
function harness.tick()
  for _, f in ipairs(harness.frames) do
    if f:IsVisible() and f.scripts.OnUpdate then harness.run(f,'OnUpdate',0.11) end
  end
end
function harness.signal(e,a)
  event=e
  for _, f in ipairs(harness.frames) do
    if f.events[e] and f.scripts.OnEvent then harness.run(f,'OnEvent',a) end
  end
  harness.tick()
end
function harness.click(f) harness.run(f,'OnClick','LeftButton'); harness.tick() end
function harness.buttons()
  local out={}
  for _, f in ipairs(harness.frames) do
    if f.kind=='Button' and f:IsVisible() then table.insert(out,f) end
  end
  return out
end
function harness.near(a,b)
  return math.abs(a-b)<0.02
end
function harness.gold(f)
  local border=f.visual._realmDeckBorder
  return border.r==1 and border.g>=0.5 and border.b<0.7
end
harness.scale=0.826446
function harness.defaults(center)
  local aux=RealmDeckTouchComponents.aux
  assert(aux.defaultScale==harness.scale)
  for _, size in ipairs({{1412,652},{1440,664}}) do
    local w,h=size[1],size[2]
    UIParent.w,UIParent.h=w,h; harness.tick()
    local x,y,bw,bh=aux.bounds()
    assert(x==1111.67 and y==162.50 and x-bw/2>=0 and x+bw/2<=1440 and y-bh/2>=0 and y+bh/2<=664)
    local cx,cy=center:GetCenter()
    assert(harness.near(cx,x*w/1440) and harness.near(cy,h-y*h/664))
    for _, b in ipairs(harness.buttons()) do
      local px,py=b:GetCenter()
      assert(px>=b.w/2 and px+b.w/2<=w and py>=b.h/2 and py+b.h/2<=h, 'clipped AUX button')
    end
    assert(not (RealmDeckTouchLayout and RealmDeckTouchLayout.aux))
  end
end
function harness.editor(width,height)
  local aux=assert(RealmDeckTouchComponents.aux)
  local bx,by,bw,bh=aux.bounds()
  assert(harness.near(bw,width*harness.scale) and harness.near(bh,height*harness.scale), 'wrong default bounds')
  aux.place(bx+40,by+20,harness.scale*1.1)
  local x,y,w,h=aux.bounds()
  assert(harness.near(x,bx+40) and harness.near(y,by+20), 'place must move bounds')
  assert(harness.near(w,bw*1.1) and harness.near(h,bh*1.1), 'place must scale bounds')
  harness.tick()
  local saved=assert(RealmDeckTouchLayout.aux)
  assert(saved[1]==bx+40 and saved[2]==by+20 and saved[3]==harness.scale*1.1)
  aux.restore(); harness.tick()
  x,y,w,h=aux.bounds()
  assert(harness.near(x,bx) and harness.near(y,by) and harness.near(w,bw) and harness.near(h,bh))
  assert(RealmDeckTouchLayout.aux==nil, 'restore must remove saved placement')
end
return harness
