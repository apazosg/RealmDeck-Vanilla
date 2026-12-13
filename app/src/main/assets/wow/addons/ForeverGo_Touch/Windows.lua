local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- Left sheet: the docked panel fills the height between the 10 dp insets, width capped at 60% of the screen and floored
-- at FLOOR_SCALE. Taint-free, the BlizzMove way: Blizzard's panel manager places the frame first, then a read-only poller
-- (its own OnUpdate, a clean execution) moves it with SetScale/SetPoint only. Nothing hooks the panel path: an addon
-- OnShow handler, and on this client even a hooksecurefunc("UpdateUIPanelPositions") post-hook, leaves ShowUIPanel
-- tainted, and CharacterFrame's status bars then throw on secret values. Nothing is written to UIPanelWindows, frame
-- attributes or Blizzard tables, and ShowUIPanel/HideUIPanel/UpdateUIPanelPositions are never called from addon code.
-- One window at a time is left to Blizzard's own left/center pushing (an addon HideUIPanel taints the delegate's slots).
-- Every window's own close button (a panel's, or any shown top-level frame found by the poller) is 1.5x with a 44 dp hit; its
-- stock scale and insets are kept in a weak table here, never on the button. The map and quest log window is one frame: it
-- keeps 5% of the screen height above and below, starts right of the camera cutout and ends at the right margin. Tabs, scroll bars and small chrome buttons only grow their hit rects, out
-- of combat. Original insets live on our entry, never as fields on the Blizzard frame. Grid buttons stay stock: a wider
-- hit there steals the next icon's tap. Panel text uses the frame scale, because SetFont on a shared FontObject would
-- taint every other user of that object.

-- POLL 0: every frame. OnUpdate runs before the frame is drawn, so a window Blizzard showed this frame is docked before it is
-- ever seen in its stock place (at 0.1 s it showed there for several frames, then jumped).
local POPUP_SCALE, CLOSE_SCALE, CLOSE_DP, FLOOR_SCALE, POLL, SCAN, MAP_EDGE = 1.3, 1.5, 44, 0.75, 0, 0.5, 0.05
local SHEET_ALPHA, DIM_ALPHA = 0.25, 0.45
-- A loot list is short: scale it so one row is a touch-sized LOOT_ROW_DP tall instead of filling the sheet. The fallback is the stock row height.
local LOOT_ROW_DP, LOOT_ROW_FALLBACK = 46, 41
local HIT_INSET, HIT_THIN, HIT_DEPTH, HIT_SMALL = 14, 4, 6, 36
-- GameMenuFrame stays stock: its Log Out/Quit buttons call protected functions, so it is never hooked, scaled or moved.
local SKIP = { CinematicFrame = true, BarberShopFrame = true, PerksProgramFrame = true, EditModeManagerFrame = true, PVPMatchScoreboard = true, PVPMatchResults = true, GameMenuFrame = true, ForeverywhereTouchMenuSheet = true, ForeverywhereTouchGoPage = true }
-- Own-frame names a client may give the talent window. PlayerSpellsFrame hosts Talents as a page (its TalentsFrame child), so it
-- docks like the map only while that page shows.
local MAPS = { WorldMapFrame = true, QuestLogFrame = true, PlayerTalentFrame = true, TalentFrame = true, ClassTalentFrame = true }
local TALENT_HOSTS = { PlayerSpellsFrame = true }
local TALENTS = { PlayerSpellsFrame = true, PlayerTalentFrame = true, TalentFrame = true, ClassTalentFrame = true }
local AREAS = { left = true, doublewide = true, center = true, centerOrLeft = true }
local CHILDREN = { MailFrame = "OpenMailFrame" }
local STRATA = { "BACKGROUND", "LOW", "MEDIUM", "HIGH", "DIALOG", "FULLSCREEN", "FULLSCREEN_DIALOG", "TOOLTIP" }

-- Direct children that never count as an attached side panel (none yet).
local SIDE_HIDE = {}

local GROUPS = {}
for group, names in pairs({
	winCharacter = { "CharacterFrame", "InspectFrame", "DressUpFrame" },
	winSpells = { "PlayerSpellsFrame", "ProfessionsBookFrame", "ProfessionsFrame", "ClassTrainerFrame", "MacroFrame", "SpellBookFrame", "PlayerTalentFrame", "TalentFrame", "ClassTalentFrame" },
	winMap = { "WorldMapFrame", "QuestLogFrame" },
	winNpc = {
		"QuestLogPopupDetailFrame", "QuestFrame", "GossipFrame", "ItemTextFrame", "MerchantFrame", "TaxiFrame", "FlightMapFrame", "PetitionFrame",
		"TabardFrame", "GuildRegistrarFrame", "StableFrame", "MailFrame", "OpenMailFrame", "TradeFrame", "LootFrame",
	},
	winBank = { "BankFrame", "GuildBankFrame", "AuctionHouseFrame", "AuctionFrame", "BlackMarketFrame" },
	winSocial = { "FriendsFrame", "RaidParentFrame", "CommunitiesFrame", "GuildFrame", "ChannelFrame" },
	winGroup = { "PVEFrame", "LFGParentFrame", "PVPUIFrame", "PVPFrame" },
	winCollections = { "CollectionsJournal", "EncounterJournal", "AchievementFrame", "CalendarFrame" },
	winMenus = { "SettingsPanel", "AddonList", "HelpFrame", "ChatConfigFrame", "KeyBindingFrame", "StaticPopup1", "StaticPopup2", "StaticPopup3", "StaticPopup4" },
}) do
	for _, name in ipairs(names) do GROUPS[name] = group end
end

local info, rights, pending, known = {}, {}, {}, {}
local closes = setmetatable({}, { __mode = "k" })
local current, dim, loggedIn, refresh

local function safe(fn, ...)
	local ok, err = pcall(fn, ...)
	if not ok then ns.Print("windows: " .. tostring(err)) end
end

-- Geometry can come back secret on the Midnight-style client; a secret number is treated as unknown, never compared.
local function num(v)
	if issecretvalue and issecretvalue(v) then return nil end

	return tonumber(v)
end

local function enabled(name) return ns.On("dockLeft") and ns.On(info[name].group) end

-- Read-only: GetUIPanelWidthUnscaled would run SetFrameAttributes (a write) from our execution on a first read.
local function size(frame)
	local function attr(key)
		local ok, v = pcall(frame.GetAttribute, frame, "UIPanelLayout-" .. key)
		return ok and num(v) or nil
	end
	-- The live height wins over a stale layout height so a footer (Settings/AddOns Okay/Cancel) is never measured away.
	local w, h = attr("width") or num(frame:GetWidth()), math.max(attr("height") or 0, num(frame:GetHeight()) or 0)
	if not (w and h > 0) then return end

	return w + (attr("extraWidth") or 0), h + (attr("extraHeight") or 0)
end

-- The frame Blizzard holds in its leftmost slot; only that one docks, a pushed center panel stays where Blizzard put it.
local function lead()
	if not GetUIPanel then return end

	return GetUIPanel("doublewide") or GetUIPanel("left") or GetUIPanel("center")
end

local function isButton(v) return type(v) == "table" and v.SetScale and v.GetHitRectInsets and v.SetHitRectInsets end

-- The frame's own close button: a parentKey, the "<Name>CloseButton" global, or a direct child named like one.
local function closeButtonOf(frame, name)
	local ok, button = pcall(function() return frame.CloseButton or frame.ClosePanelButton or (name and _G[name .. "CloseButton"]) end)
	if ok and isButton(button) then return button end
	if not frame.GetChildren then return end

	for _, child in ipairs({ frame:GetChildren() }) do
		local childName = child.GetName and child:GetName()
		if type(childName) == "string" and childName:find("CloseButton$") and isButton(child) then return child end
	end
end

-- 1.5x, and the hit rect grown so it spans CLOSE_DP on screen. Out of combat for a protected button.
local function growClose(button, on)
	if not ns.CanTouch(button) then return end

	local saved = closes[button]
	if not on then
		if not saved then return end

		closes[button] = nil
		button:SetScale(saved.scale)
		return button:SetHitRectInsets(unpack(saved.insets))
	end
	if not saved then
		local a, b, c, d = button:GetHitRectInsets()
		saved = { scale = button:GetScale(), insets = { a, b, c, d } }
		closes[button] = saved
	end
	local scale = saved.scale * CLOSE_SCALE
	if math.abs(button:GetScale() - scale) > 0.001 then button:SetScale(scale) end

	local ratio = (button.GetEffectiveScale and button:GetEffectiveScale() or scale) / (UIParent.GetEffectiveScale and UIParent:GetEffectiveScale() or 1)
	local w, h = num(button:GetWidth()), num(button:GetHeight())
	if not (ratio > 0 and w and h) then return end

	local wide, tall = math.max(0, (ns.Dp(CLOSE_DP) / ratio - w) / 2), math.max(0, (ns.Dp(CLOSE_DP) / ratio - h) / 2)
	button:SetHitRectInsets(-wide, -wide, -tall, -tall)
end

local function closeTargets(name, on)
	local button = closeButtonOf(info[name].frame, name)
	if button then growClose(button, on) end
end

-- Short axis only. A tab or bar sits against its neighbour, and a fat inset on that axis steals the next tap.
local function growThin(w, h)
	if w and h and w > h then return -HIT_THIN, -HIT_THIN, -HIT_INSET, -HIT_INSET end

	return -HIT_INSET, -HIT_INSET, -HIT_THIN, -HIT_THIN
end

local function hitInsets(root, button)
	if closes[button] or button == root.CloseButton then return end

	local name = button.GetName and button:GetName() or ""
	local w, h = num(button.GetWidth and button:GetWidth()), num(button.GetHeight and button:GetHeight())
	if name:find("ScrollUp") or name:find("ScrollDown") then return -HIT_INSET, -HIT_INSET, -HIT_INSET, -HIT_INSET end
	if name:find("Tab%d") or name:find("TabButton") or name:find("ScrollBar") then return growThin(w, h) end

	local kind = button.GetObjectType and button:GetObjectType()
	if kind == "Slider" then return growThin(w, h) end

	local parent = button.GetParent and button:GetParent()
	local small = w and h and w <= HIT_SMALL and h <= HIT_SMALL and (kind == "Button" or kind == "CheckButton")
	if parent == root and small then return -HIT_INSET, -HIT_INSET, -HIT_INSET, -HIT_INSET end
end

-- 0 is a real inset. A secret or failed read is skipped, and the saved row stays on our entry.
local function stockInsets(entry, button)
	local saved = entry.hits and entry.hits[button]
	if saved then return saved end

	local ok, a, b, c, d = pcall(button.GetHitRectInsets, button)
	a, b, c, d = num(a), num(b), num(c), num(d)
	if not (ok and a ~= nil and b ~= nil and c ~= nil and d ~= nil) then return end

	entry.hits = entry.hits or {}
	saved = { a, b, c, d }
	entry.hits[button] = saved
	return saved
end

local function applyHit(entry, root, button)
	if not (button and button.SetHitRectInsets and button.GetHitRectInsets) then return end

	local l, r, t, b = hitInsets(root, button)
	if l == nil or not stockInsets(entry, button) then return end

	safe(button.SetHitRectInsets, button, l, r, t, b)
end

local function expandHits(entry)
	local root = entry.frame
	-- ponytail: walk stops after HIT_DEPTH. Deeper chrome keeps its stock hit rect; raise the cap if a real bar sits lower.
	local function walk(frame, depth)
		if depth >= HIT_DEPTH or not (frame and frame.GetChildren) then return end

		for _, child in ipairs({ frame:GetChildren() }) do
			safe(applyHit, entry, root, child)
			walk(child, depth + 1)
		end
	end
	walk(root, 0)
end

local function revertHits(entry)
	local hits = entry.hits
	if not hits then return end

	for button, saved in pairs(hits) do
		-- A rebuilt button is a different object; drop the stale one instead of erroring on it.
		if not (button.SetHitRectInsets and pcall(button.SetHitRectInsets, button, unpack(saved))) then hits[button] = nil end
	end
end

-- SetHitRectInsets is a frame mutation, so it waits out of combat. Nothing is written on the Blizzard frame.
local function syncHits(name)
	ns.AfterCombat("winhit:" .. name, function()
		local entry = info[name]
		if not (entry and entry.kind == "panel") then return end
		if entry.applied then expandHits(entry) else revertHits(entry) end
	end)
end

local function setChildScale(name, scale)
	local child = CHILDREN[name] and _G[CHILDREN[name]]
	if child and ns.CanTouch(child) and math.abs(child:GetScale() - scale) > 0.001 then child:SetScale(scale) end
end

-- Back to the stock scale; the anchor offsets are rescaled so the frame stays where Blizzard (or we) last put it.
local function restore(name)
	local entry = info[name]
	if not entry.applied then return end

	local frame, orig = entry.frame, entry.orig
	local old = frame:GetScale()
	local point, rel, relPoint, x, y = frame:GetPoint(1)
	entry.applied, rights[name] = nil, nil
	frame:SetScale(orig.scale)
	setChildScale(name, orig.scale)
	if entry.kind == "panel" then
		closeTargets(name, false)
		syncHits(name)
	end
	x, y = num(x), num(y)
	if not (point and x and y) then return end

	frame:ClearAllPoints()
	frame:SetPoint(point, rel, relPoint, x * old / orig.scale, y * old / orig.scale)
end

-- Width in frame units of the frame plus its visible direct children that stick out on the right (the map's "Place Story" panel).
local function unionWidth(name, w)
	local entry = info[name]
	local frame = entry.frame
	if not (ns.On("winSideFit") and frame.GetChildren) then return w end

	local left, union = num(frame:GetLeft()), w
	for _, child in ipairs({ frame:GetChildren() }) do
		local right = child.GetRight and child:IsShown() and not SIDE_HIDE[child:GetName() or ""] and num(child:GetRight())
		if left and right then union = math.max(union, right - left) end
	end

	return union
end

-- Phone grid, UIParent units. L clears the camera cutout; T and B are the 10 dp sheet insets.
local function sheetInsets()
	local top, bottom = ns.Dp(10), ns.Dp(10)
	local left = ns.Cutout() + ns.Dp(10)

	return left, top, bottom
end

-- Right edge talents must stay left of: the minimap and the wheel, whichever is further left, minus 8 dp.
local function talentLimit(W)
	local limit = W - ns.Grid().R
	local wheel = ns.Wheel
	local reach = wheel and wheel.Reach and wheel.GEO and wheel.Reach(wheel.GEO)
	if reach then limit = math.min(limit, W - ns.Dp(reach)) end

	local ok, minimapLeft = pcall(function() return num(MinimapCluster:GetLeft()) end)
	if ok and minimapLeft then limit = math.min(limit, minimapLeft) end

	return limit - ns.Dp(8)
end

-- Map and quest log: 5% of the height above and below, from the cutout to the right margin; narrower than that is centred.
local function dockMap(name, w, h)
	local entry = info[name]
	local frame = entry.frame
	local W, H = ns.Screen()
	local left = ns.Cutout() + ns.Dp(10)
	local talent = TALENTS[name]
	local space = (talent and talentLimit(W) or W - ns.Grid().R) - left
	local union = unionWidth(name, w)
	local s = math.min(H * (1 - 2 * MAP_EDGE) / h, space / union)
	local x = talent and left or left + math.max(0, (space - union * s) / 2)

	if math.abs(frame:GetScale() - s) > 0.001 then frame:SetScale(s) end
	setChildScale(name, s)
	frame:ClearAllPoints()
	frame:SetPoint("TOPLEFT", UIParent, "TOPLEFT", x / s, -H * MAP_EDGE / s)
	entry.applied, rights[name] = true, x + union * s
	closeTargets(name, ns.On("bigClose"))
	syncHits(name)
end

local function isMap(name)
	if MAPS[name] then return true end
	if not TALENT_HOSTS[name] then return false end

	local ok, shown = pcall(function()
		local talents = info[name].frame.TalentsFrame
		return talents and talents:IsShown()
	end)
	return ok and not not shown
end

local function dockPanel(name)
	local entry = info[name]
	local frame = entry.frame
	local w, h = size(frame)
	if not (w and h and w > 0 and h > 0) then return end
	if isMap(name) then return dockMap(name, w, h) end

	local W, H = ns.Screen()
	local left, top, bottom = sheetInsets()
	local union = unionWidth(name, w)
	-- Height fills the sheet. The union (a side panel included) stays within 60% of the width, never under the floor.
	local s = math.max(FLOOR_SCALE, math.min((H - top - bottom) / h, 0.6 * W / union))
	-- Same top-left dock: a short list there stays above the move stick zone (bottom-left 42% of the height).
	if name == "LootFrame" then s = math.min(s, ns.Dp(LOOT_ROW_DP) / (_G.LootButton1 and num(_G.LootButton1:GetHeight()) or LOOT_ROW_FALLBACK)) end

	if math.abs(frame:GetScale() - s) > 0.001 then frame:SetScale(s) end
	setChildScale(name, s)
	frame:ClearAllPoints()
	frame:SetPoint("TOPLEFT", UIParent, "TOPLEFT", left / s, -top / s)
	entry.applied, rights[name] = true, left + union * s
	closeTargets(name, ns.On("bigClose"))
	syncHits(name)
end

-- force: the frame Blizzard is placing right now (UpdateUIPanelPositions runs before its Show).
local function apply(name, force)
	local entry = info[name]
	local frame = entry.frame
	local on = enabled(name)
	if on and entry.kind == "panel" and not (force or frame:IsShown()) then return end
	if not ns.CanTouch(frame) then return ns.AfterCombat("win:" .. name, function()
		apply(name)
		refresh()
	end) end
	if not on then return restore(name) end
	if frame.IsMaximized and frame:IsMaximized() then return end

	if entry.kind == "panel" then
		local first = lead()
		if first and first ~= frame and UIPanelWindows and UIPanelWindows[name] then return restore(name) end
		dockPanel(name)
	else
		entry.applied = true
		if math.abs(frame:GetScale() - POPUP_SCALE) > 0.001 then frame:SetScale(POPUP_SCALE) end
		if name == "StaticPopup1" then
			-- Middle of the screen; later popups chain to the first one in Blizzard's own layout.
			frame:ClearAllPoints()
			frame:SetPoint("CENTER", UIParent, "CENTER", 0, 0)
		end
	end
end

-- Blizzard's own list of open bags (the frame names differ between clients).
local function bagsShown()
	local manager = ContainerFrameSettingsManager
	local ok, shown = pcall(function() return manager and #manager:GetBagsShown() > 0 end)
	return ok and shown or false
end

-- Spellbook only: the wheel stays solid so a spell can be dragged onto it. Other spell frames still fade the HUD.
local SPELLBOOKS = { "PlayerSpellsFrame", "SpellBookFrame" }
local sheetOpen = false

local function spellbookOpen()
	for i = 1, #SPELLBOOKS do
		local frame = _G[SPELLBOOKS[i]]
		if frame and frame.IsShown and frame:IsShown() then return true end
	end
end

local function fadeHud(open)
	local list = ns.Elements and ns.Elements()
	if not list then return end

	local book = spellbookOpen()
	for i = 1, #list do
		local def = list[i]
		local frame = def.frame
		if frame and frame.SetAlpha and not def.blizz then
			local keep = def.id == "wheel" and book
			frame:SetAlpha((open and not keep) and SHEET_ALPHA or 1)
		end
	end
end

local function syncSheet(open)
	open = not not open
	fadeHud(open)
	if open == sheetOpen then return end

	sheetOpen = open
	if ns.Fire then ns.Fire("FWT_SHEET", open) end
end

-- Our frame only. Mouse stays off so a tap passes through the dim to the world.
local function updateDim(panelRight)
	local open = panelRight or (ns.On("bags") and bagsShown())
	local show = ns.On("dim") and open
	if not show then return dim and dim:Hide() end

	if not dim then
		dim = CreateFrame("Frame", nil, UIParent)
		dim:SetAllPoints(UIParent)
		dim.texture = dim:CreateTexture(nil, "BACKGROUND")
		dim.texture:SetAllPoints()
		dim.texture:SetTexture("Interface\\Buttons\\WHITE8X8")
	end
	dim:EnableMouse(false)
	local frame = current and info[current].frame or _G.ContainerFrameCombinedBags
	local strata = frame and frame:GetFrameStrata() or "MEDIUM"
	for i, name in ipairs(STRATA) do
		if name == strata then strata = STRATA[math.max(i - 1, 1)] break end
	end
	dim:SetFrameStrata(strata)
	dim.texture:SetVertexColor(0, 0, 0, DIM_ALPHA)
	dim:Show()
end

function refresh()
	local right
	for name, r in pairs(rights) do
		if info[name].frame:IsShown() and (not right or r > right) then right = r end
	end
	if current and not (info[current].frame:IsShown() and rights[current]) then current = nil end
	if not current then
		for name in pairs(rights) do
			if info[name].frame:IsShown() then current = name break end
		end
	end
	ns.SetPanelRight(right)
	updateDim(right)
	syncSheet(right or (ns.On("bags") and bagsShown()))
end

-- Any shown top-level frame with a close button, not only the registered panels (Group Finder, dialogs, third-party windows).
-- A frame without one is looked at again after MISS_TICKS scans.
local MISS_TICKS = 6
local misses, scans = setmetatable({}, { __mode = "k" }), 0

local function scanCloses()
	if not ns.On("bigClose") then return end

	scans = scans + 1
	for _, frame in ipairs({ UIParent:GetChildren() }) do
		-- Forbidden frames (Blizzard-only, e.g. the store) raise on any method call from addon code; IsForbidden is the one safe check.
		local open = not (frame.IsForbidden and frame:IsForbidden())
		local name = open and frame.GetName and frame:GetName()
		local skip = not open or known[frame] or (name and (SKIP[name] or name:find("^Foreverywhere"))) or (misses[frame] and scans - misses[frame] < MISS_TICKS)
		if not skip and frame.IsShown and frame:IsShown() then
			local button = closeButtonOf(frame, name)
			if not button then misses[frame] = scans elseif not closes[button] then safe(growClose, button, true) end
		end
	end
end

local function releaseCloses()
	if ns.On("bigClose") then return end

	ns.AfterCombat("closes", function()
		for button in pairs(closes) do safe(growClose, button, false) end
	end)
end

local function refreshAll()
	for name in pairs(info) do safe(apply, name) end
	releaseCloses()
	refresh()
end

local function register(name, kind)
	if info[name] or SKIP[name] then return end

	local frame = _G[name]
	if not (frame and frame.HookScript) then return end

	local layout = UIPanelWindows and UIPanelWindows[name]
	if kind == "panel" and not (layout and AREAS[layout.area]) and not MAPS[name] then return end

	local orig = { scale = frame:GetScale() }
	info[name] = { frame = frame, kind = kind, group = GROUPS[name] or "winOther", orig = orig }
	known[frame] = true
end

-- What the poller compares: shown, size and the right edge of attached side panels (secret numbers read as unknown).
local function signature(name)
	local frame = info[name].frame
	if not frame:IsShown() then return "" end

	local w, h = num(frame:GetWidth()), num(frame:GetHeight())
	local _, _, _, x, y = frame:GetPoint(1)
	x, y = num(x), num(y)
	-- The anchor too: Blizzard re-places a panel when another one opens, and that must re-dock it.
	return ("%s:%s:%s:%s:%s:%s:%s"):format(tostring(isMap(name)), tostring(w), tostring(h), tostring(w and unionWidth(name, w)), tostring(x and math.floor(x + 0.5)), tostring(y and math.floor(y + 0.5)), tostring(frame:GetScale()))
end

local function scan()
	for name in pairs(UIPanelWindows or {}) do
		register(name, "panel")
	end
	for i = 1, 4 do register("StaticPopup" .. i, "popup") end
end

local function closeHudMenu()
	ns.menuOpen = false
	if ns.Fire then ns.Fire("FWT_MENU", false) end
end

-- Frames the HUD shortcuts toggle. Bags and the game menu are polled beside this set.
local SHORTCUTS = {
	CharacterFrame = true, PlayerSpellsFrame = true, SpellBookFrame = true, PlayerTalentFrame = true, TalentFrame = true, ClassTalentFrame = true,
	WorldMapFrame = true, QuestLogFrame = true, FriendsFrame = true, CommunitiesFrame = true, GuildFrame = true,
	PVEFrame = true, LFGParentFrame = true, PVPUIFrame = true,
}

-- Show, hide, resize and side panels are read every POLL seconds instead of hooked (see the header).
local seen, bagsOpen, gameOpen, elapsed, scanElapsed = {}, false, false, 0, 0
local poller = CreateFrame("Frame")
poller:SetScript("OnUpdate", function(_, dt)
	scanElapsed, elapsed = scanElapsed + dt, elapsed + dt
	if scanElapsed >= SCAN and loggedIn then
		scanElapsed = 0
		safe(scanCloses)
	end
	if elapsed < POLL or not loggedIn then return end

	elapsed = 0
	local changed = false
	for name in pairs(info) do
		local now = signature(name)
		if now ~= (seen[name] or "") then
			local wasOpen, isOpen = (seen[name] or "") ~= "", now ~= ""
			if isOpen and not wasOpen then current = name end
			if info[name].kind == "panel" and wasOpen ~= isOpen and (isOpen or SHORTCUTS[name]) then closeHudMenu() end
			changed = true
			safe(apply, name)
			seen[name] = signature(name)
		end
	end
	local bags = not not bagsShown()
	if bags ~= bagsOpen then closeHudMenu() end
	if bags ~= bagsOpen then bagsOpen, changed = bags, true end
	local game = _G.GameMenuFrame
	local gameOn = not not (game and game.IsShown and game:IsShown())
	if gameOn ~= gameOpen then closeHudMenu() end
	gameOpen = gameOn
	if not changed then return end

	safe(refresh)
	-- A window just opened or moved: its close button grows now, not at the next half-second scan.
	if loggedIn then safe(scanCloses) end
end)

ns.Listen("PLAYER_LOGIN", function()
	loggedIn = true
	scan()
end)

ns.Listen("ADDON_LOADED", function()
	if loggedIn then scan() end
end)

for _, message in ipairs({ "FWT_SETTING", "FWT_SCREEN", "FWT_ENABLED" }) do ns.Listen(message, refreshAll) end

-- A layout re-anchors our HUD and would otherwise paint it solid over an open sheet.
ns.Listen("FWT_LAYOUT", function() if sheetOpen then fadeHud(true) end end)
