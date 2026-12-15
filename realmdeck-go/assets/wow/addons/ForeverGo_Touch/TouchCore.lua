-- ForeverGo Touch core: the touch-only part of ForeverGo's core (Core.lua), loaded first in ForeverGo_Touch. Everything that
-- moves, hooks or reads Blizzard frames and Edit Mode lives here, so a controller session (ForeverGo_Controller) never runs it.
--
--   ns.Rect(name)               an overlay rect in UIParent units from the top-left: left, top, right, bottom; nil
--                               when the app turned that control off.
--   ns.Dock()                   the window area: { left, right, top, topWide, narrowRight, bottom }, UIParent units
--                               from the top-left (see ns.Fit).
--   ns.Fit(w, h, target)        scale, topInset for a w x h window (unscaled units): the largest scale <= target that
--                               fits the dock. A window narrower than the top button row's left edge uses the full
--                               height; a wider one starts below that row.
--   ns.Grid()                   the phone canvas in UIParent units: w, h, insets L T R B, gap (inside a cluster),
--                               cluster (between clusters). 1 dp = UIParent height / 384. Left inset is the cutout + 10.
--   ns.Element(def)             registers a movable HUD element: def = { id, name, frame, default = { point, x, y, scale,
--                               visible }, minScale, maxScale, apply = function(place), removable, blizz }. x, y are dp toward the
--                               screen centre from the anchor point. The saved place (CharDB.layout[id] or default) is applied
--                               out of combat, and again on FWT_LAYOUT. Returns def.
--   ns.Elements()               ordered list of defs. ns.Place(id) a copy of the effective place. ns.SetPlace(id, place) saves
--                               it and fires FWT_LAYOUT(id).
--   ns.Secure                   the session header (SecureHandlerStateTemplate): attribute "session" 1/0, shown only while the
--                               session is live. Modules parent their protected roots to it.
--   ns.SetEditing(on)           out of combat: Edit Mode clears the "type" of every button under ns.Secure, and puts it back.
--                               The first combat frame puts it back in restricted code.
local ns = ForeverGoUI
if not (ns and ns.app) then return end

-- The client renders at a small size, so the addon's dp sizes look tiny on a phone. Scale every touch-interface
-- layout (stick, wheel, quick buttons, rail, HUD, hub, spellbook, minimap) to 170% of its base size.
local TOUCH_UI_SCALE = 1.7
local baseDp = ns.Dp
function ns.Dp(v) return baseDp(v * TOUCH_UI_SCALE) end

local MARGIN, FLOOR_SCALE = 16, 0.6
local appRects = type(ns.app.rects) == "table" and ns.app.rects or {}
local diagText, diagPush = ns.DiagText, ns.DiagPush

-- Edit Mode systems swap SetPoint, ClearAllPoints, SetScale and Hide for Lua that writes Edit Mode state
-- (EditModeSystemMixin:OnSystemLoad), so calling those from here taints it. The *Base copies are the original C methods.
function ns.Raw(frame, method, ...) return (frame[method .. "Base"] or frame[method])(frame, ...) end

-- Puts a Blizzard frame at point on UIParent, scale first: offsets are in the frame's own scale. A managed frame in its default
-- position is left alone, its container lays it out again on every pass.
function ns.MoveBlizz(frame, point, x, y, scale)
	if not (frame and frame.SetPoint) or not ns.CanTouch(frame) then return false end
	if frame.isManagedFrame and frame.IsInDefaultPosition and frame:IsInDefaultPosition() then return false end

	if scale then ns.Raw(frame, "SetScale", scale) end
	local s = frame.GetScale and frame:GetScale() or 1
	if not s or s == 0 then s = 1 end
	ns.Raw(frame, "ClearAllPoints")
	ns.Raw(frame, "SetPoint", point, UIParent, point, x / s, y / s)
	return true
end

local WHEEL_RESERVE_DP = 262
local elements, byId = {}, {}

-- One canvas for every touch HUD cluster. Insets are 10 top, 10 bottom, 16 right; the left inset clears the camera cutout.
local GRID_T, GRID_B, GRID_R, GRID_L, GRID_GAP, GRID_CLUSTER = 10, 10, 16, 10, 8, 16

function ns.Grid()
	local w, h = ns.Screen()
	local cut = ns.Cutout and ns.Cutout() or 0

	return {
		w = w, h = h,
		L = cut + ns.Dp(GRID_L), T = ns.Dp(GRID_T), R = ns.Dp(GRID_R), B = ns.Dp(GRID_B),
		gap = ns.Dp(GRID_GAP), cluster = ns.Dp(GRID_CLUSTER),
	}
end

-- An element's frame rect in UIParent units from the top-left, or nil while the frame has no position yet.
local function frameRect(frame)
	if not frame or not frame.GetRect then return nil end

	local l, b, w, h = frame:GetRect()
	if not l then return nil end

	local s = frame:GetEffectiveScale() / UIParent:GetEffectiveScale()
	local _, sh = ns.Screen()
	return l * s, sh - (b + h) * s, (l + w) * s, sh - b * s
end

function ns.Rect(name)
	local rect = appRects[name]
	if type(rect) == "table" then
		local w, h = ns.Screen()
		return rect[1] * w, rect[2] * h, rect[3] * w, rect[4] * h
	end

	local def = byId[name]
	if def then return frameRect(def.frame) end

	return nil
end

-- The right edge stops at the leftmost control whose centre is in the right half and below the top quarter of the screen.
local function rightLimit(w, h)
	local limit = w
	local function consider(l, t, r, b)
		if l and (l + r) / 2 > w * 0.5 and (t + b) / 2 > h * 0.25 then limit = math.min(limit, l) end
	end
	for _, rect in pairs(appRects) do
		if type(rect) == "table" then consider(rect[1] * w, rect[2] * h, rect[3] * w, rect[4] * h) end
	end
	for i = 1, #elements do
		local def = elements[i]
		if def.frame and not def.blizz and def.frame:IsShown() then consider(frameRect(def.frame)) end
	end
	-- Until Wheel.lua registers its element (or when it is off), keep the old 262 dp footprint of the spellwheel and its button column free.
	if not byId.wheel then limit = math.min(limit, w - ns.Dp(WHEEL_RESERVE_DP)) end

	return limit
end

-- Windows with the ForeverGo crest (the PortraitFrameTemplate corner: Hub.lua, Spellbook.lua) draw its ring CREST_RISE frame
-- units above their top. A window at scale (UIParent units per frame unit) whose crest may start at top (UIParent units from
-- the screen's top) puts its own top here: the whole crest on screen, 4 dp clear.
local CREST_RISE = 16
ns.CREST_RISE = CREST_RISE

function ns.CrestTop(top, scale) return top + ns.Dp(4) + CREST_RISE * scale end

-- The crest in that corner's round portrait. PortraitFrameTemplate's 62 unit slot at (-5, 7) and Blizzard's round mask inset
-- (2, 0, -2, -4): a 58 unit circle. Crest.tga's artwork (the banner's tips) reaches CREST_REACH of its half-width from the
-- centre; its corners are plain background. So it is scaled until that reach stays CREST_PAD of the circle's width clear of the
-- edge on every side, over a disc in that same background colour (the file's own bytes), so the corners melt into it.
local PORTRAIT, PORTRAIT_MASK = { size = 62, x = -5, y = 7, l = 2, t = 0, r = -2, b = 4 }, [[Interface\CharacterFrame\TempPortraitAlphaMask]]
local CREST_FILE, CREST_PAD, CREST_REACH, CREST_BACK = [[Interface\AddOns\ForeverGo\Crest]], 0.12, 65 / 64, { 16 / 255, 28 / 255, 37 / 255 }

-- The crest's side in a circle that wide; its artwork then spans circle * (1 - 2 * CREST_PAD).
function ns.CrestSize(circle) return circle * (1 - 2 * CREST_PAD) / CREST_REACH end

-- owner draws the textures (the window, or a holder above its fill); returns the crest, its disc and the mask.
function ns.CrestPortrait(owner)
	local P = PORTRAIT
	local mask = owner:CreateMaskTexture()
	mask:SetTexture(PORTRAIT_MASK, "CLAMPTOBLACKADDITIVE", "CLAMPTOBLACKADDITIVE")
	mask:SetPoint("TOPLEFT", owner, "TOPLEFT", P.x + P.l, P.y - P.t)
	mask:SetPoint("BOTTOMRIGHT", owner, "TOPLEFT", P.x + P.size + P.r, P.y - P.size + P.b)
	local back = owner:CreateTexture(nil, "OVERLAY", nil, 1)
	back:SetAllPoints(mask)
	back:SetColorTexture(CREST_BACK[1], CREST_BACK[2], CREST_BACK[3], 1)
	back:AddMaskTexture(mask)
	local crest = owner:CreateTexture(nil, "OVERLAY", nil, 2)
	local d = ns.CrestSize(P.size - P.l + P.r)
	crest:SetSize(d, d)
	crest:SetPoint("CENTER", mask, "CENTER", 0, 0)
	crest:SetTexture(CREST_FILE)
	crest:AddMaskTexture(mask)

	return crest, back, mask
end

function ns.Dock()
	local w, h = ns.Screen()
	local right = rightLimit(w, h) - MARGIN
	local rowLeft, rowTop, _, rowBottom = ns.Rect("topRow")
	local topWide, narrowRight = MARGIN, right
	if rowLeft and rowTop < h * 0.25 then
		topWide = rowBottom + MARGIN
		narrowRight = math.min(right, rowLeft - MARGIN)
	end

	-- The left edge also clears the camera cutout, which sits mid-height on the left in landscape.
	return { left = MARGIN + ns.Cutout(), right = right, top = MARGIN, topWide = topWide, narrowRight = narrowRight, bottom = h - MARGIN }
end

function ns.Fit(w, h, target)
	local dock = ns.Dock()
	local narrow = math.min(target, (dock.bottom - dock.top) / h)
	if w * narrow <= dock.narrowRight - dock.left then return math.max(narrow, FLOOR_SCALE), dock.top end

	local wide = math.min(target, (dock.bottom - dock.topWide) / h, (dock.right - dock.left) / w)
	return math.max(wide, FLOOR_SCALE), dock.topWide
end

local function copy(place)
	local out = {}
	for k, v in pairs(place) do out[k] = v end

	return out
end

function ns.Elements() return elements end

function ns.Place(id)
	local def = byId[id]
	if not def then return nil end

	local saved = ns.char and ns.char.layout[id]
	return copy(type(saved) == "table" and saved or def.default)
end

local function samePlace(a, b)
	if type(a) ~= "table" or type(b) ~= "table" then return a == b end
	for k, v in pairs(a) do if b[k] ~= v then return false end end
	for k, v in pairs(b) do if a[k] ~= v then return false end end

	return true
end

function ns.SetPlace(id, place)
	if not byId[id] or not ns.char then return end

	if not samePlace(ns.char.layout[id], place) then ns.Dirty(true) end
	ns.char.layout[id] = copy(place)
	ns.Fire("FWT_LAYOUT", id)
end

local function applyPlace(def)
	local place = ns.Place(def.id)
	if def.apply then return def.apply(place) end

	local frame = def.frame
	if not frame then return end

	local point = place.point or "CENTER"
	local scale = place.scale or 1
	local x, y = ns.Dp(place.x or 0), ns.Dp(place.y or 0)
	if point:find("RIGHT") then x = -x end
	if point:find("TOP") then y = -y end
	frame:SetScale(scale)
	frame:ClearAllPoints()
	frame:SetPoint(point, UIParent, point, x / scale, y / scale)
	if frame.SetShown then frame:SetShown(place.visible ~= false) end
end

function ns.Element(def)
	if not byId[def.id] then elements[#elements + 1] = def end
	byId[def.id] = def
	if ns.char then ns.AfterCombat("layout:" .. def.id, function() applyPlace(def) end) end

	return def
end

ns.Listen("FWT_LAYOUT", function(id)
	local def = byId[id]
	if def then ns.AfterCombat("layout:" .. id, function() applyPlace(def) end) end
end)

ns.Listen("FWT_SCREEN", function()
	for i = 1, #elements do ns.Fire("FWT_LAYOUT", elements[i].id) end
end)

ns.Secure = CreateFrame("Frame", "ForeverywhereTouchSecure", UIParent, "SecureHandlerStateTemplate")

local function syncSecure()
	local secure = ns.Secure
	if not secure.SetAttribute then return end

	local live = ns.Session()
	secure:SetAttribute("session", live and 1 or 0)
	if secure.SetShown then secure:SetShown(live) end
end

-- Before Wheel.lua and Hud.lua build under this frame. FWT_READY repeats it once saved variables are normalized. A /reload in
-- combat skips it: the protected frame can't be shown then, and FWT_READY's AfterCombat catches up.
if not InCombatLockdown() then syncSecure() end
ns.Listen("FWT_READY", function() ns.AfterCombat("session", syncSecure) end)

-- _onstate-editing (self = ns.Secure): "1" moves each descendant's "type" to "fwt-type", "0" moves it back unless something
-- set a new type meanwhile. GetChildList in combat lists only protected frames, which are the ones with a type.
ns.EDIT_SNIPPET = [[
local on = newstate == "1"
local stack = newtable()
self:GetChildList(stack)
while #stack > 0 do
	local frame = tremove(stack)
	frame:GetChildList(stack)
	local kind, kept = frame:GetAttribute("type"), frame:GetAttribute("fwt-type")
	if on and kind then
		frame:SetAttribute("fwt-type", kind)
		frame:SetAttribute("type", nil)
	elseif not on and kept then
		if kind == nil then frame:SetAttribute("type", kept) end
		frame:SetAttribute("fwt-type", nil)
	end
end
]]
-- The buttons are live from the first combat frame even when the insecure PLAYER_REGEN_DISABLED handler is late or errors
-- (Touchbars COMBAT_SNIPPET, SPTouchBars.lua L746; MIT, Straw Dynamics / rollarz).
ns.COMBAT_SNIPPET = [[if newstate == "1" and self:GetAttribute("state-editing") == "1" then self:SetAttribute("state-editing", "0") end]]

if ns.Secure.SetAttribute and RegisterStateDriver then
	ns.Secure:SetAttribute("_onstate-editing", ns.EDIT_SNIPPET)
	ns.Secure:SetAttribute("_onstate-combat", ns.COMBAT_SNIPPET)
	RegisterStateDriver(ns.Secure, "combat", "[combat] 1; 0")
end

-- The active Edit Mode layout's name: Blizzard's presets come first in activeLayout's numbering (as Hud.lua combines them).
local function layoutName()
	local ok, info = pcall(C_EditMode and C_EditMode.GetLayouts)
	if not ok or type(info) ~= "table" then return "?" end

	local manager = EditModePresetLayoutManager
	local presets = manager and manager.GetCopyOfPresetLayouts and manager:GetCopyOfPresetLayouts() or {}
	local i = info.activeLayout or 0
	local layout = i <= #presets and presets[i] or (info.layouts or {})[i - #presets]

	return layout and layout.layoutName or "?"
end

ns.LayoutName = layoutName

-- Active layout index and name; a secret index is never compared, so layoutName() is skipped.
local function activeLayout()
	local ok, info = pcall(C_EditMode and C_EditMode.GetLayouts)
	if not ok or type(info) ~= "table" then return "?", "?" end

	local i = info.activeLayout
	if issecretvalue and issecretvalue(i) then return "secret", "secret" end

	return i or "?", diagText(layoutName())
end

local function cvarStyle()
	if not GetCVar then return "?" end

	local ok, value = pcall(GetCVar, "InputDeviceInterfaceStyle")
	if not ok then return "?" end

	return diagText(value)
end

local function recordLayout(reason)
	local index, name = activeLayout()
	diagPush("layoutDiag", {
		t = time(), index = index, name = name, style = cvarStyle(),
		session = ns.Session() and "active" or "off", reason = reason,
	})
end

ns.Listen("EDIT_MODE_LAYOUTS_UPDATED", function() recordLayout("EDIT_MODE_LAYOUTS_UPDATED") end)
ns.Listen("PLAYER_ENTERING_WORLD", function() recordLayout("PLAYER_ENTERING_WORLD") end)
ns.Listen("FWT_ENABLED", function() recordLayout("FWT_ENABLED") end)
ns.Listen("CVAR_UPDATE", function(name)
	if (issecretvalue and issecretvalue(name)) or type(name) ~= "string" or name:lower() ~= "inputdeviceinterfacestyle" then return end

	recordLayout("CVAR_UPDATE")
end)

function ns.SetEditing(on)
	if InCombatLockdown() or not ns.Secure.SetAttribute then return end

	ns.Secure:SetAttribute("state-editing", on and "1" or "0")
end

ns.Listen("FWT_ENABLED", function()
	ns.AfterCombat("session", syncSecure)
end)

-- The beacon (core) learns of chat focus, Blizzard's Edit Mode and the hub opening or closing from these: only touch hooks
-- Blizzard frames. In controller mode the core polls instead.
ns.Listen("PLAYER_LOGIN", function()
	local refresh = ns.BeaconRefresh
	if not refresh then return end

	ns.beaconHooked = true
	local owner = ChatFrameUtil or _G
	local activate = ChatFrameUtil and "ActivateChat" or "ChatEdit_ActivateChat"
	local deactivate = ChatFrameUtil and "DeactivateChat" or "ChatEdit_DeactivateChat"
	if type(owner[activate]) == "function" then hooksecurefunc(owner, activate, refresh) end
	if type(owner[deactivate]) == "function" then hooksecurefunc(owner, deactivate, refresh) end

	if EditModeManagerFrame and EditModeManagerFrame.EnterEditMode then
		hooksecurefunc(EditModeManagerFrame, "EnterEditMode", refresh)
		hooksecurefunc(EditModeManagerFrame, "ExitEditMode", refresh)
	end

	-- Our own table: every open and close (close button, Escape, combat) goes through these two.
	hooksecurefunc(ns.Hub, "Open", refresh)
	hooksecurefunc(ns.Hub, "Close", refresh)
end)

-- /fgo open and the Options > AddOns page, which opens the settings hub (Hub.lua). The Options page stays a canvas of our own
-- frames, never a vertical-layout category: Options' search reads every setting initializer and tainted on ours (FCT).
local HEADER = "Touch-friendly settings for ForeverGo. They open in their own window beside the game."
local CATEGORY_NAME = "ForeverGo"
local OPEN_NAMES = "character, spells, map, bags, menu, settings, social, collections, group"

local function say(msg) ns.Print(msg) end

local function shownFirst(name, open)
	local frame = _G[name]
	if frame and frame:IsShown() then return end

	open()
end

-- Show-only openers: a second `open` of the same window leaves it open so a dump can follow.
local OPENERS = {
	character = function() ToggleCharacter("PaperDollFrame", true) end,
	spells = function() shownFirst("PlayerSpellsFrame", PlayerSpellsUtil.OpenToSpellBookTab) end,
	map = function() shownFirst("WorldMapFrame", ToggleWorldMap) end,
	bags = function() OpenAllBags() end,
	menu = function() shownFirst("GameMenuFrame", GameMenuFrame_Show or ToggleGameMenu) end,
	settings = function() shownFirst("SettingsPanel", function() SettingsPanel:Open() end) end,
	social = function() shownFirst("FriendsFrame", ToggleFriendsFrame) end,
	collections = function() shownFirst("CollectionsJournal", ToggleCollectionsJournal) end,
	group = function() shownFirst("PVEFrame", ToggleLFDParentFrame) end,
}

function ns.OpenWindow(what)
	local opener = OPENERS[what or ""]
	if not opener then return say("open <" .. OPEN_NAMES .. ">") end
	if InCombatLockdown() then return say("not in combat") end

	local ok, err = pcall(opener)
	if not ok then say("open " .. what .. " failed: " .. tostring(err)) end
end

local function buildPage()
	local page = CreateFrame("Frame")
	page.name = CATEGORY_NAME

	local title = page:CreateFontString(nil, "ARTWORK", "GameFontNormalHuge")
	title:SetPoint("TOPLEFT", 16, -16)
	title:SetText(CATEGORY_NAME)

	local hint = page:CreateFontString(nil, "ARTWORK", "GameFontHighlight")
	hint:SetPoint("TOPLEFT", 16, -48)
	hint:SetWidth(560)
	hint:SetJustifyH("LEFT")
	hint:SetText(HEADER)

	local open = CreateFrame("Button", nil, page, "UIPanelButtonTemplate")
	open:SetPoint("TOPLEFT", 16, -80)
	open:SetSize(240, 40)
	open:SetText("Open ForeverGo settings")
	open:SetScript("OnClick", function() ns.Hub.Open() end)

	return page
end

local registered = false

local function register()
	if registered or InCombatLockdown() then return end
	if not (Settings and Settings.RegisterCanvasLayoutCategory and Settings.RegisterAddOnCategory) then return end

	local ok, page = pcall(buildPage)
	if not ok then return ns.Print("options page failed: " .. tostring(page)) end

	registered = true
	Settings.RegisterAddOnCategory(Settings.RegisterCanvasLayoutCategory(page, page.name))
end

ns.Listen("PLAYER_LOGIN", register)
ns.Listen("PLAYER_REGEN_ENABLED", register)
