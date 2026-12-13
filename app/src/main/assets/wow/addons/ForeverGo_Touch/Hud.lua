local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- The touch HUD over Blizzard's own frames. Positions come from ns.HudRects() and the player's moves in our Edit Mode
-- (ForeverGoCharDB.layout, ids "blz:*"); Blizzard's Edit Mode layouts are never written, created or switched: they sync to
-- the player's PC. Settings only a layout holds (aura rows, party style, frame sizes) stay whatever the active layout says.
-- Blizzard re-applies its layout's anchors on every layout update, spec change and Edit Mode exit; we place ours again after.

-- Header width from ObjectiveTrackerContainerTemplate. The clip shows 160 dp of it; SetScale keeps the anchor corner.
local TRACKER_W, TRACKER_W_DP = 260, 160
local PLAYER_W_DP = 170
-- The pet frame's width: small enough to sit between the player frame and the quest column. It is a managed frame in
-- PlayerFrame's bottom container (moves are put back), so only its scale changes, as Blizzard's own "Frame Size" does.
local PET_W_DP = 60
-- The camera cutout sits on the left edge at mid height (about 181-203 dp). Boxes ending above CUTOUT_TOP_DP skip its inset.
local CORNER_L_DP, CUTOUT_TOP_DP = 10, 175
local UNIT_W, UNIT_H = 232, 100
-- PlayerFrame.xml: the portrait's left edge, in frame units. The quest column starts there, under the portrait.
local PORTRAIT_X = 24
-- Target sits right of the player, like Blizzard's gamepad HUD. Player and target start UNIT_RAISE_DP above the grid's top
-- inset (focus follows through the tabs row).
local UNIT_GAP_DP, UNIT_RAISE_DP = 8, 8
-- The XP bar is a thin line along the very top edge, the full screen width, over everything.
local XP_H_DP, TRACKER_GAP_DP = 3, 6
-- The aura rows end AURA_MINIMAP_GAP_DP left of the minimap's art, so they follow it.
local AURA_MINIMAP_GAP_DP = 4
-- BuffFrame.lua HORIZONTAL_LAYOUT_AURA_WIDTH/HEIGHT; 11 buffs and 8 debuffs a row growing left, as the account's layouts set
-- them (stride, icon size and padding are layout settings we never write). Icons show at AURA_SCALE through the aura frame's
-- own scale, less where a full buff row would reach the target frame.
local AURA_W, AURA_H, AURA_PAD, AURA_SCALE = 30, 40, 4, 1.7
local BUFF_MAX, DEBUFF_MAX = 32, 16
local BUFF_PER_ROW, DEBUFF_PER_ROW = 11, 8
-- Rows that show; the rest are clipped. Two buff rows and one debuff row stay above the Spellwheel's top on 1472x652 to 1734x768.
local BUFF_ROWS, DEBUFF_ROWS = 2, 1
-- BuffFrame.lua BUFF_TOOLTIP_DISPLAY_TIME / BUFF_TOOLTIP_QUEUE_SIZE.
local AURA_TIP_TIME, AURA_TIP_QUEUE = 4, 3
local MINIMAP_DP, CHAT_H_DP = 120, 48
-- The minimap's art (zone bar, clock, round map and its buttons) sits this far from the right and top screen edges.
local MINIMAP_EDGE_R_DP, MINIMAP_EDGE_T_DP = 4, 2
-- Chat ends this far left of the Jump button wherever our Edit Mode put it.
local CHAT_JUMP_GAP_DP = 6
-- Our Group | Quests switch over the left column.
local TABS_W_DP, TABS_H_DP = 150, 22
-- TouchSpec.kt: the stick zone is the bottom-left 38% x 42% of the screen (times its layout scale); the idle stick sits at
-- STICK_REST_*_FRAC of the zone with base radius STICK_R_DP at scale 1.
local STICK_ZONE_W_FRAC, STICK_ZONE_H_FRAC = 0.38, 0.42
local STICK_REST_X_FRAC, STICK_REST_Y_FRAC, STICK_R_DP = 0.3, 0.6, 56
-- TouchLayoutStore mic is BOTTOMLEFT 192 dp; TouchSpec.MIC_R_DP is 18 (diameter 36).
local MIC_LEFT_DP, MIC_SIZE_DP = 192, 26
-- Wheel.Jump / TouchLayoutStore key:JUMP: right edge and bottom edge, dp from BOTTOMRIGHT, and the diameter.
local JUMP_X_DP, JUMP_SIZE_DP = 168.5, 42
-- Wheel.Reach: the wheel's leftmost slot edge, dp from the right edge.
local WHEEL_REACH_DP = 231.1
-- Cast bar above the wheel's bottom edge.
local CAST_Y_DP = 82
-- Hub Party page: the group frames' scale, in percent.
local GROUP_SCALE = { min = 50, max = 150, default = 100 }

local function unitTop(g) return math.max(0, g.T - ns.Dp(UNIT_RAISE_DP)) end

local function playerLeft(g)
	local ph = ns.Dp(PLAYER_W_DP) * UNIT_H / UNIT_W

	return unitTop(g) + ph <= ns.Dp(CUTOUT_TOP_DP) and ns.Dp(CORNER_L_DP) or g.L
end

local function box(l, t, w, h)
	return { l = l, t = t, w = w, h = h, r = l + w, b = t + h }
end

-- Party and raid frames at this percent of their own size, per character.
function ns.HudGroupScale(value)
	local char = ns.char
	if value == nil then return char and char.hudGroupScale or GROUP_SCALE.default end
	if not char or type(value) ~= "number" then return false end

	char.hudGroupScale = math.max(GROUP_SCALE.min, math.min(GROUP_SCALE.max, value))
	ns.Dirty(true)
	if ns.HudChrome then ns.HudChrome() end
	return true
end
ns.HUD_GROUP_SCALE = GROUP_SCALE

-- The live aura container's icon scale and padding, as the active layout set them.
-- The aura frame's own layout (Blizzard's Edit Mode writes it to the AuraContainer): icon scale, padding, icons a row and the
-- side they grow from. A layout saved in Blizzard's Edit Mode can wrap at another count or grow right; the box follows it.
-- ponytail: a vertical (column) layout is boxed as if horizontal; read isHorizontal if a player ever picks it.
local function auraLayout(frame)
	local c = frame and frame.AuraContainer
	local scale, pad, stride = c and c.iconScale, c and c.iconPadding, c and c.iconStride
	scale = type(scale) == "number" and scale > 0 and scale or 1
	return scale, type(pad) == "number" and pad or AURA_PAD, type(stride) == "number" and stride > 0 and stride or nil, not not (c and c.addIconsToRight)
end

-- An aura box: its frame scale (icons at AURA_SCALE, at most maxW wide), cell, row height and the rows that show.
local function auraBox(frame, perRow, max, rows, right, top, maxW)
	local iconScale, pad, stride, growRight = auraLayout(frame)
	perRow = stride or perRow
	local unit = AURA_W * iconScale + pad
	local scale = math.min(AURA_SCALE / iconScale, maxW / (perRow * unit))
	local cell, rowH = unit * scale, (AURA_H * iconScale + pad) * scale
	local shown = math.min(math.ceil(max / perRow), rows)
	local out = box(right - perRow * cell, top, perRow * cell, shown * rowH)
	out.limit, out.rows, out.row, out.frameScale, out.growRight = perRow, shown, rowH, scale, growRight
	return out
end

local function frameSize(name)
	local frame = _G[name]
	local w = frame and frame.GetWidth and frame:GetWidth() or 0
	local h = frame and frame.GetHeight and frame:GetHeight() or 0
	local s = frame and frame.GetScale and frame:GetScale() or 1
	return (w or 0) * (s or 1), (h or 0) * (s or 1)
end

-- Rect keys the player can move in our Edit Mode: the element id, the frame its mover covers, and the corner applyChrome
-- anchors that frame by.
local MOVABLE = {
	{ key = "player", id = "blz:player", frame = "PlayerFrame", name = "Player frame", corner = "TOPLEFT" },
	{ key = "target", id = "blz:target", frame = "TargetFrame", name = "Target frame", corner = "TOPLEFT" },
	{ key = "focus", id = "blz:focus", frame = "FocusFrame", name = "Focus frame", corner = "TOPLEFT" },
	{ key = "minimap", id = "blz:minimap", frame = "MinimapCluster", name = "Minimap", corner = "TOPRIGHT" },
	{ key = "buff", id = "blz:buffs", frame = "BuffFrame", name = "Buffs", corner = "TOPRIGHT" },
	{ key = "debuff", id = "blz:debuffs", frame = "DebuffFrame", name = "Debuffs", corner = "TOPRIGHT" },
	{ key = "xp", id = "blz:xp", frame = "ForeverGoXPBar", name = "XP bar", corner = "TOPLEFT" },
	{ key = "chat", id = "blz:chat", frame = "ChatFrame1", name = "Chat", corner = "BOTTOMLEFT" },
	{ key = "cast", id = "blz:castbar", frame = "PlayerCastingBarFrame", name = "Cast bar", corner = "BOTTOM" },
	{ key = "loot", id = "blz:loot", frame = "LootFrame", name = "Loot window", corner = "TOPLEFT" },
	{ key = "vehicle", id = "blz:vehicle", frame = "MainMenuBarVehicleLeaveButton", name = "Leave vehicle", corner = "TOPLEFT" },
}
ns.HUD_MOVABLE = MOVABLE

-- A saved move puts the frame's anchoring corner where our Edit Mode dropped the frame. The drop is stored against the live
-- frame's size (EM.MoveTo), so the corner comes from that size too; the move's scale multiplies the rect.
local function moved(rects)
	local layout = ns.char and ns.char.layout
	if not (layout and ns.EditMode and ns.EditMode.RectOf) then return end

	local W, H = ns.Screen()
	for _, m in ipairs(MOVABLE) do
		local place, rect = layout[m.id], rects[m.key]
		if type(place) == "table" and rect then
			local s = type(place.scale) == "number" and place.scale > 0 and place.scale or 1
			local w, h = rect.w * s, rect.h * s
			local l, t, lw, lh = rect.l, rect.t, rect.w, rect.h
			if place.point then
				local ll, lt, lr, lb = ns.Rect(m.id)
				if ll then lw, lh = lr - ll, lb - lt end
				l, t = ns.EditMode.RectOf(place.point, ns.Dp(place.x or 0), ns.Dp(place.y or 0), lw, lh, W, H)
			end
			if m.corner == "TOPRIGHT" then l = l + lw - w end
			if m.corner == "BOTTOMLEFT" or m.corner == "BOTTOM" then t = t + lh - h end
			if m.corner == "BOTTOM" then l = l + lw / 2 - w / 2 end
			local out = box(l, t, w, h)
			for k, v in pairs(rect) do if out[k] == nil then out[k] = v end end
			out.scale, out.moved = s, true
			rects[m.key] = out
		end
	end
end

-- MinimapCluster's frame is padded past its art. The shown children give the art's box at scale s, in UIParent units measured
-- from the frame's TOPRIGHT, so it does not depend on where the frame is now.
local function minimapArt(s)
	local cluster = _G.MinimapCluster
	if not (cluster and cluster.GetChildren and cluster.GetRight) then return nil end

	local cr, ct, cs = cluster:GetRight(), cluster:GetTop(), cluster:GetEffectiveScale()
	if not (cr and ct and cs and cs > 0) then return nil end

	local r, t, l
	for _, child in ipairs({ cluster:GetChildren() }) do
		local cl, cb, cw, ch
		if child:IsShown() then cl, cb, cw, ch = child:GetRect() end
		if cl and cw > 0 and ch > 0 then
			local k = child:GetEffectiveScale() / cs
			r, t, l = math.max(r or -math.huge, (cl + cw) * k), math.max(t or -math.huge, (cb + ch) * k), math.min(l or math.huge, cl * k)
		end
	end
	if not r then return nil end

	return { dr = (cr - r) * s, dt = (ct - t) * s, w = (r - l) * s }
end

-- Screen rects in UIParent units, top-left origin. Left column: player, the Group | Quests tabs, then the quest tracker or the
-- party/raid frames in the same box, all above the stick zone. Target right of the player, focus under it.
-- Buffs and debuffs sit in the top right like the gamepad layout, right-aligned just left of the minimap's art.
-- Aura boxes reserve every row Blizzard can wrap to.
function ns.HudRects()
	local g = ns.Grid()
	local pw, ph = ns.Dp(PLAYER_W_DP), ns.Dp(PLAYER_W_DP) * UNIT_H / UNIT_W
	local player = box(playerLeft(g), unitTop(g), pw, ph)
	local stickTop = g.h * (1 - STICK_ZONE_H_FRAC)
	local mini = ns.Dp(MINIMAP_DP)
	local mw = _G.Minimap and _G.Minimap.GetWidth and _G.Minimap:GetWidth()
	local art = type(mw) == "number" and mw > 0 and minimapArt(mini / mw)
	-- Without a measured art box the frame keeps the grid's corner.
	local minimap = art and box(g.w - ns.Dp(MINIMAP_EDGE_R_DP) - mini, ns.Dp(MINIMAP_EDGE_T_DP), mini, mini) or box(g.w - g.R - mini, g.T, mini, mini)
	if art then minimap.frameR, minimap.frameT, minimap.artL = minimap.r + art.dr, minimap.t - art.dt, minimap.r - art.w end
	local miniL = minimap.artL or minimap.l
	local target = box(player.r + ns.Dp(UNIT_GAP_DP), player.t, pw, ph)
	local xp = box(0, 0, (ns.Screen()), ns.Dp(XP_H_DP))
	local auraR = miniL - ns.Dp(AURA_MINIMAP_GAP_DP)
	local auraW = auraR - target.r - g.gap
	local buff = auraBox(_G.BuffFrame, BUFF_PER_ROW, BUFF_MAX, BUFF_ROWS, auraR, g.T, auraW)
	local debuff = auraBox(_G.DebuffFrame, DEBUFF_PER_ROW, DEBUFF_MAX, DEBUFF_ROWS, auraR, buff.b + g.gap, auraW)
	local trackerL = player.l + PORTRAIT_X * pw / UNIT_W
	local petFrame = _G.PetFrame
	local petNW, petNH = petFrame and petFrame.GetWidth and petFrame:GetWidth(), petFrame and petFrame.GetHeight and petFrame:GetHeight()
	local petW = ns.Dp(PET_W_DP)
	local pet = box(trackerL, player.b, petW, type(petNW) == "number" and petNW > 0 and petW * (petNH or 0) / petNW or 0)
	local playerNW = _G.PlayerFrame and _G.PlayerFrame.GetWidth and _G.PlayerFrame:GetWidth()
	-- It inherits PlayerFrame's scale through the container.
	if pet.h > 0 and type(playerNW) == "number" and playerNW > 0 then pet.scale = petW / (petNW * pw / playerNW) end
	local tabs = box(g.L, player.b + g.gap, ns.Dp(TABS_W_DP), ns.Dp(TABS_H_DP))
	-- Under the tabs' row and clear of the tracker column, which reaches past the target's left edge on the cutout side.
	local focus = box(math.max(target.l, g.L + ns.Dp(TRACKER_W_DP) + g.gap), tabs.b + g.gap, pw, ph)
	-- Solo there are no tabs: the tracker starts right under the player.
	local grouped = IsInGroup and IsInGroup()
	local columnTop = grouped and tabs.b + g.gap or player.b + g.gap
	local tracker = box(trackerL, columnTop, ns.Dp(TRACKER_W_DP), stickTop - g.gap - columnTop)
	local party = box(g.L, columnTop, tracker.w, tracker.h)
	party.scale = ns.HudGroupScale() / 100
	local jump = ns.Wheel and ns.Wheel.Jump and ns.Wheel.GEO and ns.Wheel.Jump(ns.Wheel.GEO)
	local jumpX = jump and jump.x or JUMP_X_DP
	local jumpSize = jump and jump.size or JUMP_SIZE_DP
	local chatLeft = ns.Dp(MIC_LEFT_DP + MIC_SIZE_DP) + g.cluster
	local wheelReach = ns.Wheel and ns.Wheel.Reach and ns.Wheel.GEO and ns.Wheel.Reach(ns.Wheel.GEO) or WHEEL_REACH_DP
	local chatRight = g.w - ns.Dp(math.max(wheelReach, jumpX + jumpSize)) - math.max(g.cluster, ns.Dp(16))
	local chatH = ns.Dp(CHAT_H_DP)
	local jumpKey = _G.ForeverywhereTouchKeyJUMP
	local jl, _, _, jb = ns.Rect("key:JUMP")
	if jl and jumpKey and jumpKey:IsShown() and jb > g.h - g.B - chatH and jl > chatLeft then
		chatRight = math.min(chatRight, jl - ns.Dp(CHAT_JUMP_GAP_DP))
	end
	local chatW = math.max(ns.Dp(80), chatRight - chatLeft)
	local chat = box(chatLeft, g.h - g.B - chatH, chatW, chatH)
	local castW, castH = frameSize("PlayerCastingBarFrame")
	local cast = box((g.w - castW) / 2, g.h - ns.Dp(CAST_Y_DP) - castH, castW, castH)
	-- Loot: top centre under the minimap row, far from the wheel.
	local lootW, lootH = frameSize("LootFrame")
	local loot = box((g.w - lootW) / 2, minimap.b + g.gap, lootW, lootH)
	-- Leave vehicle: centred over the idle stick, a gap above its ring.
	local sl, st, sr, sb = ns.Rect("stick")
	if not sl then sl, st, sr, sb = 0, stickTop, g.w * STICK_ZONE_W_FRAC, g.h end
	local zoneH = sb - st
	local restX, restY = sl + (sr - sl) * STICK_REST_X_FRAC, st + zoneH * STICK_REST_Y_FRAC
	local stickR = ns.Dp(STICK_R_DP) * zoneH / (g.h * STICK_ZONE_H_FRAC)
	local vw, vh = frameSize("MainMenuBarVehicleLeaveButton")
	local vehicle = box(restX - vw / 2, restY - stickR - g.gap - vh, vw, vh)

	local rects = {
		player = player, pet = pet, xp = xp, buff = buff, debuff = debuff, tracker = tracker, tabs = tabs,
		target = target, focus = focus, party = party, chat = chat, minimap = minimap, cast = cast,
		loot = loot, vehicle = vehicle, stickTop = stickTop,
	}
	moved(rects)
	return rects
end

local function editModeOpen() return EditModeManagerFrame and (EditModeManagerFrame.editModeActive or (EditModeManagerFrame.IsShown and EditModeManagerFrame:IsShown())) end
ns.EditModeOpen = editModeOpen

local function wantHidden() return ns.On("hud") and ns.On("hudHideBars") end

-- Stock bars hidden while the session runs, without touching the Edit Mode layout (it syncs to the player's PC).
-- Bar 1 (ConsolePort hideEditModeFrame + HideBlizzard): Hide, reparent to a hidden frame and stop the events that re-show it;
-- undone the other way. Bars 2-8, stance and pet bars are parked on the hidden frame too. Protected, so out of combat only.
local BAR_EVENTS = { "PLAYER_REGEN_ENABLED", "PLAYER_REGEN_DISABLED", "ACTIONBAR_SHOWGRID", "ACTIONBAR_HIDEGRID" }
local GRID_BARS = { "StanceBar", "MultiBarBottomLeft", "MultiBarBottomRight", "MultiBarRight", "MultiBarLeft", "MultiBar5", "MultiBar6", "MultiBar7", "PetActionBar" }
local hider, barParents = nil, {}
local function park(name, hide)
	local bar = _G[name]
	if not (bar and bar.SetParent) then return end

	local main = name == "MainActionBar"
	if hide then
		if not hider then
			hider = CreateFrame("Frame")
			hider:Hide()
		end
		if bar:GetParent() == hider then return end

		barParents[name] = bar:GetParent()
		if main then
			for _, event in ipairs(BAR_EVENTS) do bar:UnregisterEvent(event) end
			ns.Raw(bar, "Hide")
		end
		bar:SetParent(hider)
	elseif barParents[name] then
		bar:SetParent(barParents[name])
		barParents[name] = nil
		if main then
			for _, event in ipairs(BAR_EVENTS) do bar:RegisterEvent(event) end
			bar:Show()
		end
	end
end

local function syncMainBar()
	if not (ns.db and not editModeOpen()) then return end

	local hide = wantHidden()
	park("MainActionBar", hide)
	for _, name in ipairs(GRID_BARS) do park(name, hide) end
end

local applyChrome, releaseChrome

-- While Blizzard's Edit Mode is open every frame we place goes back to the active layout's own anchor, so the player sees and
-- drags Blizzard's systems where the layout keeps them and no touch spot of ours can reach a layout they save.
local function request()
	ns.AfterCombat("hud", function() if releaseChrome and (not ns.On("hud") or editModeOpen()) then releaseChrome(editModeOpen()) end end)
	ns.AfterCombat("hudbar1", syncMainBar)
	ns.AfterCombat("hudchrome", function() if applyChrome then applyChrome() end end)
end

-- The hub's "Reset whole layout": EM.ResetAll already cleared the "blz:*" moves; the group scale goes back too.
function ns.HudReset()
	if not ns.char then return end

	ns.char.hudGroupScale = nil
	request()
end

-- Blizzard lays its systems and managed frames out again after ExitEditMode returns and after a layout update, partly on a
-- later frame (the managed container's pass), which used to leave unit frames, auras, the XP bar and the minimap on the
-- layout's spots. Placing again now, on the next frame and half a second on lands after that pass.
-- ponytail: fixed passes; a Blizzard re-layout later than 0.5 s stays until the next trigger (screen, setting, layout event).
local function settle()
	request()
	if not (C_Timer and C_Timer.After) then return end

	C_Timer.After(0, request)
	C_Timer.After(0.5, request)
end

local hooked
local function hookEditMode()
	if hooked or not (EditModeManagerFrame and EditModeManagerFrame.ExitEditMode) then return end

	hooked = true
	if EditModeManagerFrame.EnterEditMode then hooksecurefunc(EditModeManagerFrame, "EnterEditMode", request) end
	hooksecurefunc(EditModeManagerFrame, "ExitEditMode", settle)
end

ns.Listen("FWT_READY", request)
ns.Listen("PLAYER_ENTERING_WORLD", function() hookEditMode() request() end)
ns.Listen("EDIT_MODE_LAYOUTS_UPDATED", settle)
ns.Listen("PLAYER_SPECIALIZATION_CHANGED", request)
ns.Listen("FWT_ENABLED", request)
ns.Listen("FWT_SETTING", function(key) if key == "touch" or key == "addonUi" or key:find("^hud") then request() end end)
ns.Listen("FWT_SCREEN", request)
ns.Listen("CVAR_UPDATE", function(name) if type(name) == "string" and name:lower() == "inputdeviceinterfacestyle" then request() end end)

-- BagsBar and MicroMenuContainer stay parked on a hidden frame while the HUD is on; the Menu sheet and the Bags button replace
-- them. SetParent only, out of combat. With the HUD off they go back where they were.
local menuHider, menuSaved, applying, menuDirty = nil, {}, false, false
-- The micro buttons are parked, so their alerts ("unspent talent points", "unopened item") would point at nothing.
local PARKED = {
	"BagsBar", "MicroMenuContainer", "TalentMicroButtonAlert", "PlayerSpellsMicroButtonAlert", "CollectionsMicroButtonAlert",
	"LFDMicroButtonAlert", "EJMicroButtonAlert", "CharacterMicroButtonAlert", "GuildMicroButtonAlert", "StoreMicroButtonAlert",
	"MainMenuMicroButtonAlert", "ProfessionMicroButtonAlert",
}

local function menuOn() return ns.On("hud") and ns.On("hudMicroMenu") end

local function captureMenu(frame, name)
	if menuSaved[name] or not frame.GetParent then return end

	local points = {}
	local n = frame.GetNumPoints and frame:GetNumPoints() or 0
	for i = 1, n do
		local point, rel, relPoint, x, y = frame:GetPoint(i)
		if point then points[#points + 1] = { point, rel, relPoint, x, y } end
	end
	menuSaved[name] = { parent = frame:GetParent(), scale = frame.GetScale and frame:GetScale() or 1, points = points }
end

local function restoreMenu(frame, name)
	local orig = menuSaved[name]
	if not orig then return end

	frame:SetParent(orig.parent)
	if frame.SetScale and orig.scale ~= nil then ns.Raw(frame, "SetScale", orig.scale) end
	if frame.ClearAllPoints then
		ns.Raw(frame, "ClearAllPoints")
		for i = 1, #orig.points do ns.Raw(frame, "SetPoint", unpack(orig.points[i])) end
	end
	-- Next time the HUD turns on, recapture. The player may have moved these while it was off.
	menuSaved[name] = nil
end

local function parkMenu(frame, name)
	captureMenu(frame, name)
	menuHider = menuHider or CreateFrame("Frame")
	menuHider:Hide()
	frame:SetParent(menuHider)
end

local function applyMenuBody()
	local hudOn = menuOn()
	for _, name in ipairs(PARKED) do
		local frame = _G[name]
		if frame and frame.SetParent and not (ns.CanTouch and not ns.CanTouch(frame)) then
			if hudOn then parkMenu(frame, name) else restoreMenu(frame, name) end
		end
	end
end

local function applyMenu()
	if applying or not CreateFrame then return end
	if editModeOpen() or InCombatLockdown() then menuDirty = true return end

	menuDirty = false
	applying = true
	pcall(applyMenuBody)
	applying = false
end

local function queueMenu()
	if editModeOpen() or InCombatLockdown() then menuDirty = true end
	ns.AfterCombat("hudmenu", applyMenu)
end

ns.Listen("FWT_MENU", function(open) if open == true or open == false then ns.menuOpen = open end end)
for _, event in ipairs({ "FWT_READY", "FWT_ENABLED", "EDIT_MODE_LAYOUTS_UPDATED" }) do ns.Listen(event, queueMenu) end
ns.Listen("FWT_SETTING", function(key)
	if key == "hud" or key == "hudMicroMenu" or key == "touch" or key == "addonUi" then queueMenu() end
end)

local function drifted()
	if not menuOn() then return false end

	for _, name in ipairs(PARKED) do
		local frame = _G[name]
		if frame and frame.GetParent and frame:GetParent() ~= menuHider then return true end
	end

	return false
end

-- Blizzard's help tips ("unopened item in your collection", "unspent talent points") point at micro buttons we parked, so
-- they float over the HUD. HelpTip's own functions taint, so the live tip frames (not protected) are only made invisible and
-- click-through, and restored when the pool reuses them for something else or the micro menu comes back.
-- The tip's OK and close buttons take clicks on their own, so their mouse state is saved and restored with the tip's.
local mutedTips = {}
local function pointsAtMicro(frame)
	local region = frame.relativeRegion or (frame.GetPoint and select(2, frame:GetPoint(1)))
	local name = region and region.GetName and region:GetName()
	return type(name) == "string" and name:find("MicroButton") ~= nil
end

local function muteTip(frame)
	frame:SetAlpha(0)
	if mutedTips[frame] then return end

	local saved = {}
	for _, region in ipairs({ frame, frame:GetChildren() }) do
		if region.EnableMouse then
			saved[region] = not region.IsMouseEnabled or region:IsMouseEnabled()
			region:EnableMouse(false)
		end
	end
	mutedTips[frame] = saved
end

local function unmuteTip(frame)
	frame:SetAlpha(1)
	for region, was in pairs(mutedTips[frame]) do region:EnableMouse(was) end
	mutedTips[frame] = nil
end

function ns.MuteMicroTips()
	local pool = HelpTip and HelpTip.framePool
	if not (pool and pool.EnumerateActive) then return end

	local on = menuOn()
	for frame in pool:EnumerateActive() do
		if on and pointsAtMicro(frame) then muteTip(frame) elseif mutedTips[frame] then unmuteTip(frame) end
	end
end

-- Blizzard reparents BagsBar and the micro menu back. Poll our frame; a hook on theirs taints.
-- A dirty apply (Edit Mode or combat) waits for the first tick outside both.
local menuWatcher, menuElapsed = nil, 0
local function watchMenu()
	if menuWatcher or not CreateFrame then return end

	menuWatcher = CreateFrame("Frame")
	if not menuWatcher.SetScript then return end

	menuWatcher:SetScript("OnUpdate", function(_, dt)
		menuElapsed = menuElapsed + (dt or 0)
		if menuElapsed < 0.1 then return end

		menuElapsed = 0
		if editModeOpen() or InCombatLockdown() then return end
		if menuDirty then return ns.AfterCombat("hudmenu", applyMenu) end

		local ok, needs = pcall(drifted)
		if ok and needs then ns.AfterCombat("hudmenu", applyMenu) end
		pcall(ns.MuteMicroTips)
	end)
end
watchMenu()
-- Keeps the poller referenced. An unreferenced frame is collected and the OnUpdate stops.
ns.Listen("FWT_MENU", watchMenu)

-- Out of combat only: unit-frame scale, minimap scale, the XP line, and the scrollable tracker clip.
local chromeSaved = {}
-- For /fgo hud: whether MoveBlizz took each aura frame (false: managed and in its default spot), and the last applyChrome.
local placed, lastApply = {}, nil
local trackerClip, trackerChild, trackerFade, trackerDrag, trackerHider

-- The frame the tabs show or hide: the ForeverGo quest box (Quests.lua) when questBox is on, else the Blizzard tracker clip.
function ns.TrackerBox() return ns.On("questBox") and ns.Quests and ns.Quests.frame or trackerClip end

local function captureChrome(frame)
	if chromeSaved[frame] or not frame.GetParent then return end

	local points = {}
	local n = frame.GetNumPoints and frame:GetNumPoints() or 0
	for i = 1, n do
		local point, rel, relPoint, x, y = frame:GetPoint(i)
		if point then points[#points + 1] = { point, rel, relPoint, x, y } end
	end
	chromeSaved[frame] = { parent = frame:GetParent(), scale = frame.GetScale and frame:GetScale() or 1, points = points, clamped = frame.IsClampedToScreen and frame:IsClampedToScreen() }
end

local function restoreChrome(frame, anchors)
	local orig = chromeSaved[frame]
	if not frame or not orig or (ns.CanTouch and not ns.CanTouch(frame)) then return end

	if orig.parent and frame.SetParent then frame:SetParent(orig.parent) end
	if frame.SetScale and orig.scale then ns.Raw(frame, "SetScale", orig.scale) end
	if orig.clamped ~= nil and frame.SetClampedToScreen then frame:SetClampedToScreen(orig.clamped) end
	if anchors and frame.ClearAllPoints then
		ns.Raw(frame, "ClearAllPoints")
		for i = 1, #orig.points do ns.Raw(frame, "SetPoint", unpack(orig.points[i])) end
	end
	chromeSaved[frame] = nil
end

local function placeScaled(frame, scale, point, x, y)
	if not (frame and frame.SetScale and frame.SetPoint) or not ns.CanTouch(frame) then return end
	if type(scale) ~= "number" or scale <= 0 then return end

	captureChrome(frame)
	ns.MoveBlizz(frame, point, x, y, scale)
end

local function placeWidth(frame, rect)
	local w = frame and frame.GetWidth and frame:GetWidth()
	if type(w) ~= "number" or w <= 0 then return end

	placeScaled(frame, rect.w / w, "TOPLEFT", rect.l, -rect.t)
end

-- Our own XP bar on the band. Blizzard's container sits in its bottom managed-frame container: moving or resizing it starts a
-- layout pass that puts it back, so the drift poll moved it again and it blinked, and stretching its art smeared it. It now
-- stays where Blizzard puts it, at alpha 0 and without mouse (an invisible bar would still catch fingers as UI). Ours is a thin
-- line of the same atlases: background, fill, rested prediction and 19 dividers over 20 segments (the gamepad layout this
-- client runs), the dividers at the native 3:10 width to height. No frame art: at a few pixels it only blurs the line.
local XP_SEGMENTS = 20
local XP_EVENTS = { "PLAYER_XP_UPDATE", "UPDATE_EXHAUSTION", "PLAYER_LEVEL_UP", "PLAYER_ENTERING_WORLD", "PLAYER_UPDATE_RESTING" }
local xpBar, xpMouse, xpShown, xpFillW = nil, {}, false, 0

-- XP values are secret in combat on this client: a secret one keeps the last paint.
local function secretXP(...)
	for i = 1, select("#", ...) do
		if issecretvalue and issecretvalue((select(i, ...))) then return true end
	end

	return false
end

local function xpWanted()
	local rules = _G.GameRulesUtil
	if rules and rules.CanShowExperienceBar then return not not rules.CanShowExperienceBar() end

	return not (IsXPUserDisabled and IsXPUserDisabled()) and not (IsPlayerAtEffectiveMaxLevel and IsPlayerAtEffectiveMaxLevel())
end

local function paintXP()
	if not (xpBar and UnitXP and UnitXPMax) then return end

	local cur, max, rest = UnitXP("player"), UnitXPMax("player"), GetXPExhaustion and GetXPExhaustion()
	if secretXP(cur, max, rest) or type(cur) ~= "number" or type(max) ~= "number" or max <= 0 then return end

	local rested = type(rest) == "number" and rest > 0
	local fill = xpBar.fill
	fill:SetStatusBarTexture(rested and "UI-HUD-ExperienceBar-Fill-Rested" or "UI-HUD-ExperienceBar-Fill-Experience")
	fill:SetMinMaxValues(0, max)
	fill:SetValue(cur)
	xpBar.rested:SetShown(rested)
	if rested then xpBar.rested:SetWidth(math.max(1, math.min(cur + rest, max) / max * xpFillW)) end
	xpBar.value, xpBar.max = cur, max
end

-- Blizzard's container and every frame under it: alpha 0 and no mouse while ours shows, the saved mouse state back after.
local function mouseOff(frame)
	for _, child in ipairs({ frame:GetChildren() }) do
		if xpMouse[child] == nil and child.IsMouseEnabled then xpMouse[child] = not not child:IsMouseEnabled() end
		if child.EnableMouse then child:EnableMouse(false) end
		if child.GetChildren then mouseOff(child) end
	end
end

local function nativeXP(on)
	local container = _G.MainStatusTrackingBarContainer
	if not container then return end

	if on then
		ns.Raw(container, "SetAlpha", 1)
		for child, was in pairs(xpMouse) do child:EnableMouse(was) end
		xpMouse = {}
		return
	end
	-- Blizzard's fade-in puts alpha 1 back on a bar change; the poll hides it again.
	if next(xpMouse) and container.GetAlpha and container:GetAlpha() == 0 then return end
	ns.Raw(container, "SetAlpha", 0)
	if container.GetChildren then mouseOff(container) end
end

local function buildXP()
	if xpBar or not CreateFrame then return xpBar end

	local bar = CreateFrame("Frame", "ForeverGoXPBar", UIParent)
	bar:SetFrameStrata("HIGH")
	bar:Hide()
	bar.bg = bar:CreateTexture(nil, "BACKGROUND")
	bar.bg:SetAtlas("UI-HUD-ExperienceBar-Background")
	bar.rested = bar:CreateTexture(nil, "ARTWORK")
	bar.rested:SetAtlas("UI-HUD-ExperienceBar-Fill-Prediction")
	bar.fill = CreateFrame("StatusBar", nil, bar)
	local top = CreateFrame("Frame", nil, bar)
	top:SetAllPoints()
	bar.dividers = {}
	for i = 1, XP_SEGMENTS - 1 do
		bar.dividers[i] = top:CreateTexture(nil, "OVERLAY", nil, 1)
		bar.dividers[i]:SetAtlas("ui-hud-experiencebar-divider")
	end
	bar:SetScript("OnEvent", function(_, event)
		if event == "PLAYER_LEVEL_UP" and xpShown and not xpWanted() then
			xpShown = false
			bar:Hide()
			return nativeXP(true)
		end
		paintXP()
	end)
	for _, event in ipairs(XP_EVENTS) do pcall(bar.RegisterEvent, bar, event) end
	xpBar = bar
	return bar
end
buildXP()
ns.HudXPBuild = buildXP

local function placeXP(rect)
	local bar = buildXP()
	if not bar then return end

	local place = ns.char and ns.char.layout and ns.char.layout["blz:xp"]
	xpShown = xpWanted() and not (type(place) == "table" and place.visible == false)
	bar:ClearAllPoints()
	bar:SetPoint("TOPLEFT", UIParent, "TOPLEFT", rect.l, -rect.t)
	bar:SetSize(rect.w, rect.h)
	bar.fill:SetAllPoints()
	bar.bg:SetAllPoints()
	bar.rested:ClearAllPoints()
	bar.rested:SetPoint("TOPLEFT", bar.fill, "TOPLEFT")
	bar.rested:SetPoint("BOTTOMLEFT", bar.fill, "BOTTOMLEFT")
	for i, d in ipairs(bar.dividers) do
		d:SetSize(rect.h * 0.3, rect.h)
		d:ClearAllPoints()
		d:SetPoint("LEFT", bar, "LEFT", i * rect.w / XP_SEGMENTS - rect.h * 0.15, 0)
	end
	xpFillW = rect.w
	bar:SetShown(xpShown)
	nativeXP(not xpShown)
	if xpShown then paintXP() end
end

local function releaseXP()
	if xpBar then xpBar:Hide() end
	xpShown = false
	nativeXP(true)
end

local DRAG_SLOP = 6 -- UIParent units. A shorter move is a tap and reaches the quest line.

local function cursorY()
	if not GetCursorPosition then return 0 end

	local _, y = GetCursorPosition()
	local scale = UIParent and UIParent.GetEffectiveScale and UIParent:GetEffectiveScale() or 1
	if not scale or scale == 0 then scale = 1 end

	return y / scale
end

local function scrollMax(frame)
	local child = frame.GetScrollChild and frame:GetScrollChild()
	local content = child and child.GetHeight and child:GetHeight() or 0
	local view = frame.GetHeight and frame:GetHeight() or 0

	return math.max(0, content - view)
end

local function scrollTo(frame, y)
	if InCombatLockdown() or not frame.SetVerticalScroll then return end

	local maxS = scrollMax(frame)
	if y < 0 then y = 0 end
	if y > maxS then y = maxS end
	frame:SetVerticalScroll(y)
	if trackerFade and trackerFade.SetShown then trackerFade:SetShown(y < maxS - 1) end
end

local function trackerOver(frame)
	if frame.IsMouseOver then return frame:IsMouseOver() end
	if MouseIsOver then return MouseIsOver(frame) end
end

local function trackerUpdate(self)
	local down = IsMouseButtonDown and IsMouseButtonDown("LeftButton")
	if down and (trackerOver(self) or trackerDrag) then
		local y = cursorY()
		if not trackerDrag then
			trackerDrag = { y = y, scroll = self.GetVerticalScroll and self:GetVerticalScroll() or 0, moved = false }
		elseif not trackerDrag.moved and math.abs(y - trackerDrag.y) >= DRAG_SLOP then
			trackerDrag.moved = true
		end
		if trackerDrag.moved then scrollTo(self, trackerDrag.scroll + (trackerDrag.y - y)) end
	else
		trackerDrag = nil
	end
	local frame = ObjectiveTrackerFrame
	local live = ns.On("hud") and ns.On("hudTracker") and not editModeOpen()
	if live and frame and trackerChild and frame.GetParent and frame:GetParent() ~= trackerChild and not InCombatLockdown() then
		ns.AfterCombat("hudchrome", applyChrome)
	elseif self.IsShown and self:IsShown() and not live then
		ns.AfterCombat("hudchrome", applyChrome)
	end
end

local function ensureTrackerClip()
	if trackerClip or not CreateFrame then return trackerClip end

	trackerClip = CreateFrame("ScrollFrame", "ForeverywhereTouchTrackerClip", UIParent)
	if trackerClip.EnableMouse then trackerClip:EnableMouse(true) end
	if trackerClip.EnableMouseWheel then trackerClip:EnableMouseWheel(true) end
	-- A click still reaches the quest button; the drag below only starts after DRAG_SLOP.
	if trackerClip.SetPropagateMouseClicks then trackerClip:SetPropagateMouseClicks(true) end
	trackerChild = CreateFrame("Frame", nil, trackerClip)
	if trackerClip.SetScrollChild then trackerClip:SetScrollChild(trackerChild) end
	trackerFade = trackerClip.CreateTexture and trackerClip:CreateTexture(nil, "OVERLAY")
	if trackerFade then
		trackerFade:SetTexture("Interface\\Buttons\\WHITE8X8")
		if trackerFade.SetGradient and CreateColor then
			trackerFade:SetGradient("VERTICAL", CreateColor(0, 0, 0, 0), CreateColor(0, 0, 0, 0.8))
		elseif trackerFade.SetVertexColor then
			trackerFade:SetVertexColor(0, 0, 0, 0.45)
		end
		trackerFade:SetPoint("BOTTOMLEFT", trackerClip, "BOTTOMLEFT", 0, 0)
		trackerFade:SetPoint("BOTTOMRIGHT", trackerClip, "BOTTOMRIGHT", 0, 0)
		trackerFade:SetHeight(ns.Dp(16))
	end
	if trackerClip.SetScript then
		trackerClip:SetScript("OnMouseWheel", function(frame, delta)
			if InCombatLockdown() then return end
			local y = frame.GetVerticalScroll and frame:GetVerticalScroll() or 0
			scrollTo(frame, y - (delta or 0) * ns.Dp(24))
		end)
		trackerClip:SetScript("OnUpdate", trackerUpdate)
	end

	return trackerClip
end

-- questBox: Blizzard's tracker is parked on a hidden parent (restoreChrome brings it back) and the quest box takes the rect.
local function parkTracker(frame)
	if trackerClip and UnregisterStateDriver then UnregisterStateDriver(trackerClip, "visibility") end
	if trackerClip and trackerClip.Hide then trackerClip:Hide() end
	if not frame or (ns.CanTouch and not ns.CanTouch(frame)) then return end

	captureChrome(frame)
	trackerHider = trackerHider or CreateFrame("Frame")
	trackerHider:Hide()
	frame:SetParent(trackerHider)
end

local function polestarLoaded()
	local loaded = C_AddOns and C_AddOns.IsAddOnLoaded or IsAddOnLoaded
	return loaded and loaded("Polestar")
end

local function placeTracker(rect)
	local frame = ObjectiveTrackerFrame
	local on = ns.On("hud") and ns.On("hudTracker") and not editModeOpen()
	if ns.On("hud") and not editModeOpen() and polestarLoaded() then
		if ns.Quests then ns.Quests.Place(nil) end
		return parkTracker(frame)
	end
	local boxed = on and ns.Quests and ns.On("questBox") and rect.h > 0
	-- Visible off in our Edit Mode hides the box and keeps Blizzard's tracker parked: the quests go away, not the box's style.
	local shown = boxed and (ns.Place and ns.Place("quests") or {}).visible ~= false
	if ns.Quests then ns.Quests.Place(shown and rect or nil) end
	if boxed then return parkTracker(frame) end
	if not on or not frame or rect.h <= 0 then
		if frame then restoreChrome(frame, true) end
		if trackerClip and trackerClip.Hide then trackerClip:Hide() end
		return
	end
	if ns.CanTouch and not ns.CanTouch(frame) then return end

	local clip = ensureTrackerClip()
	if not (clip and trackerChild) then return end

	clip:SetSize(rect.w, rect.h)
	clip:ClearAllPoints()
	clip:SetPoint("TOPLEFT", UIParent, "TOPLEFT", rect.l, -rect.t)
	if clip.Show then clip:Show() end
	captureChrome(frame)
	local scale = ns.Dp(TRACKER_W_DP) / TRACKER_W
	frame:SetParent(trackerChild)
	ns.Raw(frame, "SetScale", scale)
	ns.Raw(frame, "ClearAllPoints")
	ns.Raw(frame, "SetPoint", "TOPLEFT", trackerChild, "TOPLEFT", 0, 0)
	local th = (frame.GetHeight and frame:GetHeight() or 0) * scale
	if trackerChild.SetSize then trackerChild:SetSize(rect.w, math.max(th, rect.h)) end
	if clip.GetVerticalScroll then scrollTo(clip, clip:GetVerticalScroll() or 0) end
end

local CHROME_UNITS = { "PlayerFrame", "PetFrame", "TargetFrame", "FocusFrame", "PartyFrame", "CompactPartyFrame", "CompactRaidFrameContainer" }
-- Frames only the HUD places; with it off they go back to the active layout's anchor.
local CHROME_OWN = { "BuffFrame", "DebuffFrame", "ChatFrame1", "PlayerCastingBarFrame" }
local chatSize, blzHider
local auraClips, auraShields = {}, {}

-- A frame the player hid in our Edit Mode waits on a hidden parent; protected ones only change out of combat (applyChrome).
local function showMovable(frame, id)
	local orig = chromeSaved[frame]
	if not (orig and frame.SetParent) then return end

	local place = ns.char and ns.char.layout[id]
	if type(place) == "table" and place.visible == false and CreateFrame then
		blzHider = blzHider or CreateFrame("Frame")
		blzHider:Hide()
		return frame:SetParent(blzHider)
	end
	if blzHider and frame:GetParent() == blzHider then frame:SetParent(orig.parent) end
end

local function releaseChat()
	local chat = _G.ChatFrame1
	if chat and chatSize and chromeSaved[chat] then chat:SetSize(chatSize[1], chatSize[2]) end
	chatSize = nil
end

-- LootFrame:Open re-anchors to the active layout (or the cursor) every time; LOOT_OPENED puts it back on our rect a frame
-- later. It is not protected, so this runs in combat too.
local function placeLoot(rect)
	local loot = _G.LootFrame
	if not (loot and loot.SetPoint) then return end
	rect = rect or ns.HudRects().loot

	captureChrome(loot)
	ns.MoveBlizz(loot, "TOPLEFT", rect.l, -rect.t)
end

-- The leave-vehicle button is a child of MainActionBar, which the HUD parks on a hidden frame. It moves to UIParent and back only
-- while hidden: changing a shown button's visibility would run its OnShow (Edit Mode's bar layout) from our code. Blizzard still
-- decides when it shows (CanExitVehicle on the main bar state).
local function vehicleParent(parent)
	local button = _G.MainMenuBarVehicleLeaveButton
	if not (button and button.SetParent) or button:IsShown() or button:GetParent() == parent then return false end

	button:SetParent(parent)
	return true
end

local function placeVehicle(rect)
	local button = _G.MainMenuBarVehicleLeaveButton
	if not (button and button.SetPoint) or not ns.CanTouch(button) then return end

	captureChrome(button)
	vehicleParent(UIParent)
	ns.MoveBlizz(button, "TOPLEFT", rect.l, -rect.t)
end

local function releaseVehicle()
	local button = _G.MainMenuBarVehicleLeaveButton
	local orig = button and chromeSaved[button]
	if not orig or button:IsShown() then return end

	restoreChrome(button, true)
end

-- Where each frame we place ended up after applyChrome: anchor 1 and scale. Released frames are not watched.
local placedAt = {}

local function spotOf(frame)
	local point, rel, relPoint, x, y = frame:GetPoint(1)
	return { point, rel, relPoint, x, y, frame.GetScale and frame:GetScale() or 1 }
end

releaseChrome = function(anchors)
	placedAt = {}
	for i = 1, #CHROME_UNITS do
		if _G[CHROME_UNITS[i]] then restoreChrome(_G[CHROME_UNITS[i]], anchors) end
	end
	if MinimapCluster then restoreChrome(MinimapCluster, anchors) end
	releaseChat()
	for i = 1, #CHROME_OWN do
		if _G[CHROME_OWN[i]] then restoreChrome(_G[CHROME_OWN[i]], true) end
	end
	-- Points still name the clip after SetParent, and Edit Mode hides that clip. Put the saved anchors back.
	if ObjectiveTrackerFrame then restoreChrome(ObjectiveTrackerFrame, true) end
	-- The Group tab's visibility driver would reopen the clip; it goes first.
	if trackerClip and UnregisterStateDriver then UnregisterStateDriver(trackerClip, "visibility") end
	if trackerClip and trackerClip.Hide then trackerClip:Hide() end
	if ns.Quests then ns.Quests.Place(nil) end
	releaseXP()
	for _, clip in pairs(auraClips) do clip:Hide() end
	for _, shield in pairs(auraShields) do shield:Hide() end
	if _G.LootFrame then restoreChrome(_G.LootFrame, true) end
	releaseVehicle()
end

-- Scale is the frame's own (as the active layout left it) times the player's Edit Mode scale.
local function placeOwn(frame, rect, point, x, y)
	if not (frame and frame.SetPoint) or not ns.CanTouch(frame) then return end

	captureChrome(frame)
	local orig = chromeSaved[frame]
	ns.MoveBlizz(frame, point, x, y, (orig and orig.scale or 1) * (rect.scale or 1))
end

-- The app turns a still finger held 450 ms into a right click (GestureReducer, TouchSpec.HOLD_RIGHT_CLICK_MS), and a right click
-- on a buff is Blizzard's CancelUnitBuff. A mouse-enabled shield of our own over each aura box takes every click, so no touch
-- reaches the aura buttons; while the cursor rests on an icon the shield shows that aura's tooltip, right-aligned under it.
local function auraUnder(frame)
	for _, button in ipairs(frame.auraFrames or {}) do
		if button.hasValidInfo and button:IsVisible() and button:IsMouseOver() then return button end
	end
end

local function shieldTip(shield)
	local tip = _G.GameTooltip
	local button = shield:IsMouseOver() and auraUnder(shield.aura) or nil
	if button == shield.tipFor then return end

	shield.tipFor = button
	if not button then
		if tip:GetOwner() == shield then tip:Hide() end
		return
	end

	-- AuraButtonMixin:OnEnter's three cases.
	local info = button.buttonInfo or {}
	tip:SetOwner(shield, "ANCHOR_NONE")
	ns.AuraTipPlace(tip, button)
	if button.auraType == "TempEnchant" then
		tip:SetInventoryItem("player", button:GetID())
	elseif button.deadlyInstanceID then
		tip:SetUnitDebuffByAuraInstanceID("player", button.deadlyInstanceID, button:GetFilter())
	elseif info.auraInstanceID then
		tip:SetUnitAuraByAuraInstanceID("player", info.auraInstanceID)
	end
	tip:Show()
end

local function shieldAura(frame, rect)
	if not CreateFrame then return end

	local shield = auraShields[frame]
	if not shield then
		shield = CreateFrame("Frame", nil, UIParent)
		shield.aura = frame
		shield.fgAuraShield = true
		shield:EnableMouse(true)
		shield:SetScript("OnUpdate", shieldTip)
		shield:SetScript("OnHide", function(self) self.tipFor = nil if _G.GameTooltip:GetOwner() == self then _G.GameTooltip:Hide() end end)
		auraShields[frame] = shield
	end
	shield:SetFrameStrata(frame:GetFrameStrata())
	shield:SetFrameLevel(frame:GetFrameLevel() + 50)
	shield:ClearAllPoints()
	shield:SetPoint("TOPLEFT", UIParent, "TOPLEFT", rect.l, -rect.t)
	shield:SetSize(rect.w, rect.h)
	shield:Show()
end

local function hideShield(frame) if auraShields[frame] then auraShields[frame]:Hide() end end

-- Buffs and debuffs at the box's frame scale times the player's Edit Mode scale, inside a clip of the rows that show: the
-- stride is a layout setting, so a long list wraps on and the clip cuts it off at the row cap.
-- Shown icons in the first row of a grow-right aura frame, as of its last placement.
local auraShown = {}
-- DebuffFrame's list ends in private-aura anchors that stay shown and empty: only a button Blizzard filled (buttonInfo) is a cell.
local function liveAura(button) return button:IsShown() and button.buttonInfo ~= nil end

local function firstRow(frame, limit)
	local n = 0
	for _, button in ipairs(frame.auraFrames or {}) do
		if liveAura(button) then n = n + 1 end
	end

	return math.min(n, limit or n)
end

-- Right edge of the first row of shown aura buttons, in UIParent units. Nil when none of them report a right edge.
local function auraRowRight(frame, limit)
	local maxRight, n = nil, 0
	local ui = UIParent and UIParent:GetEffectiveScale()
	if not ui or ui == 0 then ui = 1 end
	for _, button in ipairs(frame.auraFrames or {}) do
		if liveAura(button) then
			n = n + 1
			if n > limit then break end
			local right = button.GetRight and button:GetRight()
			if right then
				local bs = button.GetEffectiveScale and button:GetEffectiveScale() or 1
				right = right * bs / ui
				if not maxRight or right > maxRight then maxRight = right end
			end
		end
	end
	return maxRight
end

local function placeAura(frame, rect, W)
	if not (frame and frame.SetPoint) or not ns.CanTouch(frame) then return end
	if blzHider and frame:GetParent() == blzHider then return hideShield(frame) end

	captureChrome(frame)
	-- The aura frame is wider than its row (stride cells) and clamped to the screen, so a row ending at the minimap would push
	-- its empty tail off screen and the clamp would drag the icons back left.
	if frame.SetClampedToScreen then frame:SetClampedToScreen(false) end
	-- Icons always end at the box's right edge, next to the minimap. Growing left (the account's layouts) that is the frame's
	-- right edge. Growing right, the container does not start its first icon at the frame's left, so the row is placed by the
	-- cell count and then shifted by the measured right edge. The poll re-places, and re-measures, when the count changes,
	-- out of combat only (a buff gained in a fight waits for its end).
	local x = rect.r - W
	local point = rect.growRight and "TOPLEFT" or "TOPRIGHT"
	local scale = (rect.frameScale or 1) * (rect.scale or 1)
	auraShown[frame] = nil
	if rect.growRight then
		local n = firstRow(frame, rect.limit)
		x = rect.r - n * rect.w / rect.limit
		auraShown[frame] = { n = n, limit = rect.limit, x = x, rect = rect, scale = scale }
	end
	placed[frame] = ns.MoveBlizz(frame, point, x, -rect.t, scale)
	if not CreateFrame then return end

	local clip = auraClips[frame]
	if not clip then
		clip = CreateFrame("Frame", nil, UIParent)
		if clip.SetClipsChildren then clip:SetClipsChildren(true) end
		auraClips[frame] = clip
	end
	if frame.GetFrameStrata and clip.SetFrameStrata then clip:SetFrameStrata(frame:GetFrameStrata()) end
	clip:ClearAllPoints()
	clip:SetPoint("TOPLEFT", UIParent, "TOPLEFT", 0, -rect.t)
	clip:SetSize(W, rect.h)
	clip:Show()
	if frame:GetParent() ~= clip then frame:SetParent(clip) end
	shieldAura(frame, rect)
end

local function placeChat(rect, W, H)
	local chat = _G.ChatFrame1
	if not chat then return end
	if not ns.On("hudChat") then return releaseChat(), restoreChrome(chat, true) end
	-- Chat.lua lifts it over the keyboard while typing and puts it back itself.
	if ns.ChatLifted and ns.ChatLifted() then return end

	captureChrome(chat)
	ns.MoveBlizz(chat, "BOTTOMLEFT", rect.l, H - rect.b)
	-- Chat.lua folds the height, so only a new width (ours changed, or a layout apply reset it) sets the size again.
	if math.abs((chat:GetWidth() or 0) - rect.w) < 0.5 then return end

	chatSize = chatSize or { chat:GetWidth(), chat:GetHeight() }
	chat:SetSize(rect.w, rect.h)
	if ns.ChatRelayout then ns.ChatRelayout() end
end

applyChrome = function()
	if not ns.db or InCombatLockdown() then return end

	lastApply = GetTime and GetTime() or 0

	local on = ns.On("hud") and not editModeOpen()
	if not on then return releaseChrome(editModeOpen()) end

	local rects, g = ns.HudRects(), ns.Grid()
	local W, H = g.w, g.h
	local cast = _G.PlayerCastingBarFrame
	if ns.On("hudUnitFrames") then
		placeWidth(_G.PlayerFrame, rects.player)
		placeWidth(_G.TargetFrame, rects.target)
		placeWidth(_G.FocusFrame, rects.focus)
		local petFrame = _G.PetFrame
		if rects.pet.scale and petFrame and ns.CanTouch(petFrame) then
			captureChrome(petFrame)
			ns.Raw(petFrame, "SetScale", rects.pet.scale)
		end
		-- A fixed scale: the live height is 0 or a sliver solo and grows per member (and is stale on GROUP_ROSTER_UPDATE).
		local party = rects.party
		placeScaled(_G.PartyFrame or _G.CompactPartyFrame, party.scale, "TOPLEFT", party.l, -party.t)
		placeScaled(_G.CompactRaidFrameContainer, party.scale, "TOPLEFT", party.l, -party.t)
		-- Locked to the player frame in the active layout: it follows that frame.
		if cast and not cast.attachedToPlayerFrame then
			local c = rects.cast
			placeOwn(cast, c, "BOTTOM", c.l + c.w / 2 - W / 2, H - c.b)
		end
	else
		for i = 1, #CHROME_UNITS do
			if _G[CHROME_UNITS[i]] then restoreChrome(_G[CHROME_UNITS[i]], true) end
		end
		if cast then restoreChrome(cast, true) end
	end
	local cluster, mini = MinimapCluster, Minimap
	local mw = ns.On("hudMinimap") and mini and mini.GetWidth and mini:GetWidth()
	if cluster and type(mw) == "number" and mw > 0 then
		local m = rects.minimap
		-- A saved move stores the frame's own corner; the default rect is the art's.
		local fr, ft = m.r, m.t
		if m.frameR and not m.moved then fr, ft = m.frameR, m.frameT end
		placeScaled(cluster, m.w / mw, "TOPRIGHT", fr - W, -ft)
	elseif cluster then
		restoreChrome(cluster, true)
	end
	placeChat(rects.chat, W, H)
	placeLoot(rects.loot)
	placeVehicle(rects.vehicle)
	for _, m in ipairs(ns.HUD_MOVABLE) do
		local frame = _G[m.frame]
		if frame then showMovable(frame, m.id) end
	end
	for key, name in pairs({ buff = "BuffFrame", debuff = "DebuffFrame" }) do
		local frame = _G[name]
		if frame and ns.On("hudBuffs") then
			placeAura(frame, rects[key], W)
		elseif frame then
			restoreChrome(frame, true)
			if auraClips[frame] then auraClips[frame]:Hide() end
			hideShield(frame)
		end
	end
	placeXP(rects.xp)
	placeTracker(rects.tracker)
	-- placeTracker shows the clip; the Group tab may want it hidden.
	if ns.HudTabs then ns.HudTabs.paint() end
	placedAt = {}
	for frame in pairs(chromeSaved) do
		if frame.GetPoint and (frame.GetNumPoints and frame:GetNumPoints() or 0) > 0 then placedAt[frame] = spotOf(frame) end
	end
end

-- True when Blizzard moved one of our frames since applyChrome: a layout apply after Edit Mode, the managed containers' pass
-- (status bars on XP and reputation changes), aura frames re-anchored by their system.
-- A grow-right row is placed by its cell count; the icons' real right edge is only known once the game has laid them out
-- (a frame later, and again after every Blizzard aura pass), so the poll shifts the row until its last icon ends at the box edge.
function ns.AuraFlush(frame)
	local at = auraShown[frame]
	local right = at and auraRowRight(frame, at.limit or 0)
	if not right or math.abs(at.rect.r - right) <= 0.5 then return end

	at.x = at.x + at.rect.r - right
	placed[frame] = ns.MoveBlizz(frame, "TOPLEFT", at.x, -at.rect.t, at.scale)
	if placedAt[frame] then placedAt[frame] = spotOf(frame) end
end

function ns.HudDrifted()
	for frame, want in pairs(placedAt) do
		local point, rel, relPoint, x, y = frame:GetPoint(1)
		if point ~= want[1] or rel ~= want[2] or relPoint ~= want[3] or x ~= want[4] or y ~= want[5] then return true end
		if (frame.GetScale and frame:GetScale() or 1) ~= want[6] then return true end
	end

	return false
end

-- Polled, like the menu watcher: a hook on Blizzard's layout functions taints, and their passes come at any time (the first
-- frame after Edit Mode exits, every XP gain). Edit Mode and combat are left alone; the apply waits for both to end.
-- ponytail: a 0.25 s poll of up to ~14 frames (GetPoint + GetScale each, no allocation); idle while Edit Mode is open, in combat
-- or with the HUD off. A frame Blizzard re-anchors every frame would re-apply four times a second.
function ns.HudTick()
	if editModeOpen() or not ns.On("hud") then return end
	if xpShown then nativeXP(false) end
	if InCombatLockdown() then return end
	for frame, at in pairs(auraShown) do
		if firstRow(frame, at.limit) ~= at.n then return applyChrome() end
	end
	for frame in pairs(auraShown) do ns.AuraFlush(frame) end
	if ns.HudDrifted() then applyChrome() end
end

local chromeWatcher, chromeElapsed
local function watchChrome()
	if chromeWatcher or not CreateFrame then return end

	chromeWatcher, chromeElapsed = CreateFrame("Frame"), 0
	if not chromeWatcher.SetScript then return end

	chromeWatcher:SetScript("OnUpdate", function(_, dt)
		chromeElapsed = chromeElapsed + (dt or 0)
		if chromeElapsed < 0.25 then return end

		chromeElapsed = 0
		ns.HudTick()
	end)
end
watchChrome()
ns.Listen("FWT_READY", watchChrome)

local function applyTracker() ns.AfterCombat("hudchrome", applyChrome) end
ns.HudChrome = applyTracker

-- /fgo hud: one line per frame we place, for a phone report through chat. No player data, only frame names and numbers.
local function fmt(v) return type(v) == "number" and string.format("%.1f", v) or tostring(v and (v.GetName and v:GetName() or "frame")) end
function ns.HudReport()
	local ui = UIParent and UIParent:GetEffectiveScale()
	local out = { string.format("hud %s, poll %s, edit %s, combat %s, last apply %s s ago", tostring(ns.On("hud")), chromeWatcher and "on" or "off",
		tostring(not not editModeOpen()), tostring(not not InCombatLockdown()), lastApply and GetTime and fmt(GetTime() - lastApply) or "never") }
	local rects = ns.HudRects()
	for key, name in pairs({ buff = "BuffFrame", debuff = "DebuffFrame" }) do
		local frame, r = _G[name], rects[key]
		local c = frame and frame.AuraContainer
		if frame and r then
			out[#out + 1] = string.format("%s box l%s r%s t%s minimap gap %s scale %s growRight %s stride %s iconScale %s moved %s managed %s default %s", name, fmt(r.l), fmt(r.r),
				fmt(r.t), fmt((rects.minimap.artL or rects.minimap.l) - r.r), fmt(r.frameScale), tostring(r.growRight), fmt(c and c.iconStride), fmt(c and c.iconScale), tostring(placed[frame]),
				tostring(not not frame.isManagedFrame), tostring(frame.IsInDefaultPosition and frame:IsInDefaultPosition() or false))
		end
	end
	for frame, at in pairs(auraShown) do
		out[#out + 1] = string.format("%s row n %d right %s box r %s x %s", fmt(frame), at.n, fmt(auraRowRight(frame, at.limit or 0)), fmt(at.rect.r), fmt(at.x))
		local function edges(f)
			if not (f and f.GetLeft and f:GetLeft()) then return "nil" end
			local k = f:GetEffectiveScale() / ui
			local p1, rel, p2, ox, oy = f:GetPoint(1)
			return string.format("l%s r%s parent %s pt %s %s %s %s,%s n%d", fmt(f:GetLeft() * k), fmt(f:GetRight() * k), fmt(f:GetParent()), tostring(p1), fmt(rel), tostring(p2), fmt(ox), fmt(oy), f:GetNumPoints())
		end
		local b1 = frame.auraFrames and frame.auraFrames[1]
		out[#out + 1] = "  frame " .. tostring(select(2, pcall(edges, frame)))
		out[#out + 1] = "  container " .. tostring(select(2, pcall(edges, frame.AuraContainer)))
		out[#out + 1] = "  icon1 " .. tostring(select(2, pcall(edges, b1)))
	end
	local xp = rects.xp
	out[#out + 1] = string.format("xp band l%s t%s w%s h%s", fmt(xp.l), fmt(xp.t), fmt(xp.w), fmt(xp.h))
	local native = _G.MainStatusTrackingBarContainer
	out[#out + 1] = string.format("xp bar ours shown %s value %s/%s segments %d, native alpha %s", tostring(xpShown), fmt(xpBar and xpBar.value),
		fmt(xpBar and xpBar.max), XP_SEGMENTS, fmt(native and native.GetAlpha and native:GetAlpha()))
	for frame, want in pairs(placedAt) do
		local point, rel, relPoint, x, y = frame:GetPoint(1)
		local l, t = frame.GetLeft and frame:GetLeft(), frame.GetTop and frame:GetTop()
		out[#out + 1] = string.format("%s want %s %s %s %s,%s x%s | now %s %s %s %s,%s x%s | screen l%s top%s", fmt(frame), tostring(want[1]), fmt(want[2]),
			tostring(want[3]), fmt(want[4]), fmt(want[5]), fmt(want[6]), tostring(point), fmt(rel), tostring(relPoint), fmt(x), fmt(y),
			fmt(frame.GetScale and frame:GetScale()), fmt(l and l * frame:GetEffectiveScale() / ui),
			fmt(t and t * frame:GetEffectiveScale() / ui))
	end

	if type(ForeverGoDB) == "table" then ForeverGoDB.lastHud = out end
	return out
end
-- Blizzard frames in our Edit Mode. Their moves feed ns.HudRects(); Reset and the hub's reset clear them like any element.
for _, m in ipairs(MOVABLE) do
	local frame = _G[m.frame]
	if frame then ns.Element({ id = m.id, name = m.name, frame = frame, default = {}, blizz = true, apply = applyTracker }) end
end
if hooksecurefunc and ObjectiveTrackerFrame and type(ObjectiveTrackerFrame.ApplySystemAnchor) == "function" then
	pcall(hooksecurefunc, ObjectiveTrackerFrame, "ApplySystemAnchor", applyTracker)
end
for _, event in ipairs({ "FWT_READY", "FWT_ENABLED", "EDIT_MODE_LAYOUTS_UPDATED" }) do ns.Listen(event, function() ns.AfterCombat("hudchrome", applyChrome) end) end
-- The chat's right edge follows the Jump button, which moves on its own or with the wheel cluster it is linked to.
ns.Listen("FWT_LAYOUT", function(id) if id == "key:JUMP" or id == "wheel" then applyTracker() end end)
ns.Listen("LOOT_OPENED", function()
	if not (C_Timer and ns.db and ns.On("hud")) or editModeOpen() then return end

	C_Timer.After(0, function() placeLoot() end)
end)
-- The button hides as the player leaves the vehicle: the reparent that waited for that runs now (out of combat).
ns.Listen("UNIT_EXITED_VEHICLE", function(unit)
	if unit ~= "player" or not C_Timer then return end

	C_Timer.After(0, request)
end)

-- Group | Quests tabs over the left column ------------------------------------------------------------------------------
-- In a group the tracker and the party/raid frames share one box; the tabs pick which one shows. A transparent frame still
-- takes taps, so the hidden side is really hidden: our tracker clip is shown or hidden, the Blizzard group frames are parked
-- on a hidden parent. Both only out of combat; a tab tapped in combat applies when combat ends. Solo: no tabs, the tracker.
local GROUP_FRAMES = { "PartyFrame", "CompactPartyFrame", "CompactRaidFrameContainer" }
local tabBar, tabButtons, groupHider
local groupParents = {}

function ns.HudTab()
	local grouped = IsInGroup and IsInGroup()
	if not grouped then return "quests", false end

	return (ns.char and ns.char.hudTab) == "quests" and "quests" or "group", true
end

local function paintTabs()
	if not tabBar then return end

	local tab, grouped = ns.HudTab()
	local on = ns.On("hud") and ns.On("hudUnitFrames") and not editModeOpen()
	tabBar:SetShown(on and grouped)
	for id, button in pairs(tabButtons) do
		local active = id == tab
		button.back:SetColorTexture(active and 0.35 or 0, active and 0.25 or 0, active and 0.05 or 0, active and 0.9 or 0.55)
		button.text:SetTextColor(active and 1 or 0.8, active and 0.82 or 0.76, active and 0.3 or 0.6)
	end
	local showGroup = on and grouped and tab == "group"
	local wantsGroup = on and (ns.char and ns.char.hudTab) ~= "quests"
	ns.AfterCombat("hudtabs:apply", function()
		local hudOn = ns.On("hud") and not editModeOpen()
		local box = ns.TrackerBox()
		if box and box.SetShown and hudOn then
			-- A state driver switches the box in combat too, so joining a group mid-fight still swaps tracker for party.
			if UnregisterStateDriver then UnregisterStateDriver(box, "visibility") end
			if not ns.On("hudTracker") or polestarLoaded() then
				box:Hide()
			elseif wantsGroup and RegisterStateDriver then
				RegisterStateDriver(box, "visibility", "[group] hide; show")
				-- The driver only acts on a state change; Quests.Place / placeTracker just called Show() over the party frames.
				box:SetShown(not grouped)
			else
				box:SetShown(not showGroup)
			end
		end
		groupHider = groupHider or (CreateFrame and CreateFrame("Frame"))
		if groupHider and groupHider.Hide then groupHider:Hide() end
		for i = 1, #GROUP_FRAMES do
			local frame = _G[GROUP_FRAMES[i]]
			if frame and frame.SetParent and frame.GetParent then
				local parked = groupHider and frame:GetParent() == groupHider
				if on and grouped and not showGroup and not parked then
					groupParents[frame] = frame:GetParent()
					frame:SetParent(groupHider)
				elseif (showGroup or not on or not grouped) and parked then
					frame:SetParent(groupParents[frame] or UIParent)
					groupParents[frame] = nil
				end
			end
		end
	end)
end

local function makeTabs()
	if tabBar or not CreateFrame then return end

	local bar = CreateFrame("Frame", "ForeverywhereTouchHudTabs", UIParent)
	-- Spec stubs hand back bare tables; a real frame has these.
	if not (bar and bar.ClearAllPoints and bar.CreateTexture) then return end

	tabBar = bar
	tabBar:SetFrameStrata("MEDIUM")
	tabButtons = {}
	for _, spec in ipairs({ { "group", GROUP or "Group" }, { "quests", QUESTS_LABEL or "Quests" } }) do
		local id, label = spec[1], spec[2]
		local button = CreateFrame("Button", nil, tabBar)
		button.back = button:CreateTexture(nil, "BACKGROUND")
		button.back:SetAllPoints()
		button.text = button:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
		button.text:SetPoint("CENTER")
		button.text:SetText(label)
		button:SetScript("OnClick", function()
			if ns.char then ns.char.hudTab = id end
			paintTabs()
		end)
		tabButtons[id] = button
	end
end

local function placeTabs()
	makeTabs()
	if not tabBar then return end

	local r = ns.HudRects().tabs
	tabBar:ClearAllPoints()
	tabBar:SetPoint("TOPLEFT", UIParent, "TOPLEFT", r.l, -r.t)
	tabBar:SetSize(r.w, r.h)
	local half = r.w / 2
	tabButtons.group:ClearAllPoints()
	tabButtons.group:SetPoint("TOPLEFT", tabBar, "TOPLEFT", 0, 0)
	tabButtons.group:SetSize(half - 1, r.h)
	tabButtons.quests:ClearAllPoints()
	tabButtons.quests:SetPoint("TOPRIGHT", tabBar, "TOPRIGHT", 0, 0)
	tabButtons.quests:SetSize(half - 1, r.h)
	paintTabs()
end

ns.HudTabs = { paint = paintTabs, place = placeTabs, frame = function() return tabBar, tabButtons end }

-- /fwtouch party: each group frame's state in an on-screen box (chat is hard to read on the phone). Tap the box to close.
local partyDebug

function ns.HudPartyLines()
	local function str(v) return tostring(v) end
	local function name(frame)
		if not frame then return "nil" end

		local ok, n = pcall(frame.GetName, frame)
		return ok and n or str(frame)
	end
	local raidStyle = EditModeManagerFrame and EditModeManagerFrame.UseRaidStylePartyFrames and select(2, pcall(EditModeManagerFrame.UseRaidStylePartyFrames, EditModeManagerFrame))
	local lines = { ("group %s raid %s tab %s raidStyle %s combat %s"):format(str(IsInGroup and IsInGroup()), str(IsInRaid and IsInRaid()), str(ns.HudTab()), str(raidStyle), str(InCombatLockdown())) }
	for _, key in ipairs({ "PartyFrame", "CompactPartyFrame", "CompactRaidFrameContainer", "CompactRaidFrameManager" }) do
		local f = _G[key]
		if not f then
			lines[#lines + 1] = key .. ": missing"
		else
			local l, b, w, h = f:GetRect()
			local point, rel, relPoint, x, y = f:GetPoint(1)
			lines[#lines + 1] = ("%s: shown %s visible %s alpha %s/%s scale %s/%s rect %s,%s %sx%s point %s %s %s %s,%s parent %s"):format(key, str(f:IsShown()),
				str(f:IsVisible()), str(f:GetAlpha()), str(f:GetEffectiveAlpha()), str(f:GetScale()), str(f:GetEffectiveScale()), str(l), str(b), str(w), str(h),
				str(point), name(rel), str(relPoint), str(x), str(y), name(f:GetParent()))
		end
	end
	local r = ns.HudRects().party
	lines[#lines + 1] = ("rect party l %s t %s w %s h %s scale %s"):format(str(r.l), str(r.t), str(r.w), str(r.h), str(r.scale or 1))
	return lines
end

function ns.HudPartyDebug()
	if not partyDebug then
		partyDebug = CreateFrame("Frame", "ForeverywhereTouchPartyDebug", UIParent)
		partyDebug:SetFrameStrata("FULLSCREEN_DIALOG")
		partyDebug:SetPoint("CENTER")
		partyDebug:EnableMouse(true)
		partyDebug:SetScript("OnMouseUp", partyDebug.Hide)
		local back = partyDebug:CreateTexture(nil, "BACKGROUND")
		back:SetAllPoints()
		back:SetColorTexture(0, 0, 0, 0.85)
		partyDebug.text = partyDebug:CreateFontString(nil, "OVERLAY", "GameFontHighlightSmall")
		partyDebug.text:SetPoint("TOPLEFT", ns.Dp(8), -ns.Dp(8))
		partyDebug.text:SetJustifyH("LEFT")
	end
	local w = UIParent:GetWidth() * 0.9
	partyDebug.text:SetWidth(w - ns.Dp(16))
	partyDebug.text:SetText(table.concat(ns.HudPartyLines(), "\n"))
	partyDebug:SetSize(w, partyDebug.text:GetStringHeight() + ns.Dp(16))
	partyDebug:Show()
end
for _, event in ipairs({ "FWT_READY", "FWT_SCREEN", "FWT_ENABLED", "PLAYER_ENTERING_WORLD", "EDIT_MODE_LAYOUTS_UPDATED" }) do ns.Listen(event, placeTabs) end
ns.Listen("GROUP_ROSTER_UPDATE", function()
	paintTabs()
	ns.AfterCombat("hudchrome", applyChrome)
end)
ns.Listen("FWT_SETTING", function(key) if key == "hud" or key == "hudUnitFrames" then paintTabs() end end)

-- Only the app's voice button stays for chat: Blizzard's chat side buttons go while the touch session runs.
local CHAT_BUTTONS = { "ChatFrameMenuButton", "ChatFrameChannelButton", "ChatFrameToggleVoiceDeafenButton", "ChatFrameToggleVoiceMuteButton", "QuickJoinToastButton" }
local chatHider, chatParents = nil, {}
local function applyChatButtons()
	if not CreateFrame then return end

	chatHider = chatHider or CreateFrame("Frame")
	chatHider:Hide()
	local hide = ns.On("hud") and ns.On("hudChat")
	for _, name in ipairs(CHAT_BUTTONS) do
		local button = _G[name]
		if button and ns.CanTouch(button) then
			chatParents[name] = chatParents[name] or button:GetParent()
			button:SetParent(hide and chatHider or chatParents[name])
		end
	end
end
for _, event in ipairs({ "FWT_READY", "FWT_ENABLED", "EDIT_MODE_LAYOUTS_UPDATED" }) do ns.Listen(event, function() ns.AfterCombat("hudchatbuttons", applyChatButtons) end) end

-- Exports the active Edit Mode layout as Blizzard's own share string in SavedVariables. Export only, for backup and
-- debug: the addon never imports or overwrites a layout.
local function exportLayout()
	if not (C_EditMode and C_EditMode.GetLayouts and C_EditMode.ConvertLayoutInfoToString) or not ns.db then return end

	local ok, data = pcall(C_EditMode.GetLayouts)
	if not ok or not data or not data.layouts then return end

	local presets = (EditModePresetLayoutManager and EditModePresetLayoutManager.GetCopyOfPresetLayouts and EditModePresetLayoutManager:GetCopyOfPresetLayouts()) or {}
	local index = data.activeLayout - #presets
	local info = data.layouts[index]
	if not info then return end

	local okString, text = pcall(C_EditMode.ConvertLayoutInfoToString, info)
	if okString and type(text) == "string" then ns.db.layoutExport = { name = info.layoutName, text = text } end
end
for _, event in ipairs({ "PLAYER_ENTERING_WORLD", "EDIT_MODE_LAYOUTS_UPDATED" }) do ns.Listen(event, function() ns.AfterCombat("hudexport", exportLayout) end) end

-- Blizzard's gamepad UI shows a new or refreshed player aura in BuffFrameTooltip for 4 s (BuffFrameMixin:ShowNextAuraForTooltip),
-- but BuffFrame only builds that queue when the gamepad UI is on at load. Touch mode gets the same queue in a tooltip of our
-- own: up to 3, harmful first, a tap clears it, and it moves left of the Spellwheel when it would cover it. It sits bottom-centre
-- on the screen's centre line, just above the chat, like every other tooltip.
local auraTip, tipQueue, tipTimer = nil, {}, nil

local function tipWanted()
	if InputUtil and InputUtil.IsGamepadUIEnabled and InputUtil.IsGamepadUIEnabled() then return false end
	if C_CVar and C_CVar.GetCVar and C_CVar.GetCVar("GamepadShowAutoAuraTooltip") == "0" then return false end

	return ns.On("hud") and ns.On("hudBuffs")
end

local function auraButton(id)
	for _, parent in ipairs({ _G.BuffFrame, _G.DebuffFrame }) do
		for _, button in ipairs(parent and parent.auraFrames or {}) do
			local info = button.buttonInfo
			if button.hasValidInfo and info and info.auraInstanceID == id and button:IsVisible() then return button end
		end
	end
end

local function dropTip(id)
	if id ~= nil and id == tipQueue[1] then
		if tipTimer then tipTimer:Cancel() end
		tipTimer = nil
		if auraTip then auraTip:Hide() end
	end
	for i = #tipQueue, 1, -1 do
		if tipQueue[i] == id then table.remove(tipQueue, i) end
	end
end

local function queueTip(id, harmful)
	if id == nil or #tipQueue >= AURA_TIP_QUEUE then return end
	for _, queued in ipairs(tipQueue) do
		if queued == id then return end
	end

	if harmful then
		dropTip(tipQueue[1])
		table.insert(tipQueue, 1, id)
	else
		tipQueue[#tipQueue + 1] = id
	end
end

local function clearTips()
	dropTip(tipQueue[1])
	for i = #tipQueue, 1, -1 do tipQueue[i] = nil end
end

local function clearWheel()
	local wl, wt = ns.Rect("wheel")
	local l, b, w, h = auraTip:GetRect()
	if not (wl and l) then return end

	local s = auraTip:GetEffectiveScale() / UIParent:GetEffectiveScale()
	local _, sh = ns.Screen()
	local top, right, bottom = sh - (b + h) * s, (l + w) * s, sh - b * s
	if right <= wl or bottom <= wt then return end

	auraTip:ClearAllPoints()
	auraTip:SetPoint("TOPRIGHT", UIParent, "TOPLEFT", (wl - ns.Grid().gap) / s, -top / s)
end

local showTip
local function nextTip()
	tipTimer = nil
	dropTip(tipQueue[1])
	showTip()
end

showTip = function()
	local id = tipQueue[1]
	if id == nil or tipTimer or not (C_Timer and C_Timer.NewTimer) then return end

	-- One frame later, like Blizzard: BuffFrame lays out its buttons on the same UNIT_AURA.
	tipTimer = C_Timer.NewTimer(0, function()
		local button = auraButton(id)
		if not (button and tipWanted()) then return nextTip() end

		if not auraTip then
			auraTip = CreateFrame("GameTooltip", "ForeverGoAuraTip", UIParent, "GameTooltipTemplate")
			auraTip:EnableMouse(true)
			auraTip:SetScript("OnMouseUp", clearTips)
			auraTip:SetClampedToScreen(true)
		end
		auraTip:SetOwner(button, "ANCHOR_NONE")
		ns.AuraTipPlace(auraTip, button)
		auraTip:SetUnitAuraByAuraInstanceID("player", id)
		clearWheel()
		tipTimer = C_Timer.NewTimer(AURA_TIP_TIME, nextTip)
	end)
end

ns.HudAuraTip = { queue = tipQueue, add = queueTip, drop = dropTip, show = showTip, clear = clearTips }
ns.Listen("UNIT_AURA", function(unit, info)
	-- In combat the payload is secret: even a boolean test taints, so the tooltip just sits those updates out.
	if unit ~= "player" or type(info) ~= "table" or (issecretvalue and issecretvalue(info.isFullUpdate)) or info.isFullUpdate then return end
	if not tipWanted() then return clearTips() end

	for _, aura in ipairs(info.addedAuras or {}) do queueTip(aura.auraInstanceID, aura.isHarmful) end
	for _, id in ipairs(info.updatedAuraInstanceIDs or {}) do queueTip(id) end
	for _, id in ipairs(info.removedAuraInstanceIDs or {}) do dropTip(id) end
	showTip()
end)

-- Tooltips sit bottom-centre on the screen's centre line, just above the chat (ns.HudRects().chat), at Blizzard's own width.
-- On our own anchor frame; GameTooltip is only owned and pointed, never hooked.
local tipAnchor

function ns.TipPlace(tip)
	local chat = ns.HudRects().chat
	local screenWidth = ns.Screen()
	local gap = ns.Dp(4)
	tipAnchor = tipAnchor or CreateFrame("Frame", "ForeverGoTipAnchor", UIParent)
	tipAnchor:SetSize(1, 1)
	tipAnchor:ClearAllPoints()
	tipAnchor:SetPoint("BOTTOM", UIParent, "TOPLEFT", screenWidth / 2, -(chat.t - gap))
	tip:ClearAllPoints()
	tip:SetPoint("BOTTOM", tipAnchor, "BOTTOM", 0, 0)
end

-- Buffs and debuffs keep their tooltip under the icon, right edges aligned (the row ends at the minimap); the tooltip's
-- screen clamp keeps it on screen. The watcher and the post-call below leave a tip owned by an aura shield alone.
function ns.AuraTipPlace(tip, button)
	tip:ClearAllPoints()
	tip:SetPoint("TOPRIGHT", button, "BOTTOMRIGHT", 0, -ns.Dp(4))
end

local function auraOwned(tip)
	local owner = tip:GetOwner()
	return owner and rawget(owner, "fgAuraShield")
end

-- A shown GameTooltip that did not place itself is re-pointed onto that anchor while the HUD and the touch session are on.
-- Edit Mode is left alone. Open bag, bank, merchant and spellbook owners are not detected: ns.PanelRight() is an edge, not
-- those frames. ShoppingTooltip1/2 keep Blizzard's anchor on GameTooltip.
local function watchHeldTip()
	local tip = _G.GameTooltip
	if not (tip and tip:IsShown() and ns.On("hud") and ns.Session()) or editModeOpen() or auraOwned(tip) then return end

	local p, rel = tip:GetPoint(1)
	if tip:GetNumPoints() == 1 and tipAnchor and rel == tipAnchor and p == "BOTTOM" then return end

	ns.TipPlace(tip)
	tip:Show()
end
ns.HudHeldTip = watchHeldTip
if CreateFrame then CreateFrame("Frame"):SetScript("OnUpdate", watchHeldTip) end
-- The watcher above runs once a frame and can come after the frame that first draws the tooltip in Blizzard's place. The
-- data post-call runs while the tooltip is being filled, before it is drawn: the official callback, not a frame hook, and it
-- reads none of the data (secret in combat).
if TooltipDataProcessor and TooltipDataProcessor.AddTooltipPostCall and Enum and Enum.TooltipDataType then
	TooltipDataProcessor.AddTooltipPostCall(TooltipDataProcessor.AllTypes or "ALL", function(tip)
		if tip ~= _G.GameTooltip or not (ns.On("hud") and ns.Session()) or editModeOpen() or auraOwned(tip) then return end

		ns.TipPlace(tip)
	end)
end
