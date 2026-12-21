local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- ForeverGo quest box: the watched quests in Blizzard's tracker fonts, colours and art, inside the HUD tracker rect. With
-- questBox on, Hud.lua parks ObjectiveTrackerFrame and calls ns.Quests.Place(rect) instead of clipping the Blizzard tracker.
-- The box holds secure quest-item buttons, which makes it and its scroll frame protected: Show/Hide/SetPoint/SetScale run out
-- of combat or through the tabs' state driver. In combat only texts and colours are repainted (SetText/SetTextColor); rows,
-- item buttons and their attributes, sizes, anchors and shown state wait for ns.AfterCombat. Once an item button exists,
-- scrolling waits too. The list ends on a whole quest: the scroll view is cut to the last row that fits fully. Every quest API call is pcall'd: the client mixes Classic globals and C_QuestLog.

-- Drawn in the units of Blizzard's 260-wide tracker shown 160 dp wide, so the stock fonts keep the clipped tracker's size.
local TRACKER_W, TRACKER_DP = 260, 160
local BAR_DP, MIN_THUMB_DP = 4, 14
-- TOGGLE_DP: ObjectiveTrackerModuleMinimizeButtonTemplate's 16 tracker units.
local W_DP, HEADER_DP, ROW_DP, GAP_DP, ITEM_DP, ICON_DP, TOGGLE_DP = 150, 20, 28, 6, 26, 10, 10
-- The header atlas has transparent side margins; the art overshoots the box on both sides so the dark bar spans the title's first
-- letter and the toggle (ponytail: fixed guess, read the atlas margins if Blizzard changes the art).
local HIT_DP, TOGGLE_PAD_DP, ART_OVERSHOOT_DP = 32, 4, 14
-- The background reaches BG_PAD_DP past the box on every side; its edges fade out over BG_FADE_DP.
local BG_PAD_DP, BG_FADE_DP = 6, 10
local MAX_LINES, MAX_LOG, MAX_ITEMS = 3, 10, 6
local LONG_PRESS, THROTTLE, DRAG_SLOP, WHEEL_DP = 0.5, 0.2, 6, 24
local MASK = [[Interface\CharacterFrame\TempPortraitAlphaMask]]
local RING, RING_SCALE, ICON_CROP = "talents-node-circle-yellow", 1.06, 0.07
local HEADER_FONTS = { "ObjectiveTrackerHeaderFont", "GameFontNormalMed2", "GameFontNormal" }
local LINE_FONTS = { "ObjectiveTrackerLineFont", "ObjectiveFont", "GameFontHighlightSmall" }
local HEADER_ATLASES = { "UI-QuestTracker-Primary-Objective-Header", "Objective-Header" }
local BAR_ATLASES = { track = "minimal-scrollbar-track-middle", thumb = "minimal-scrollbar-small-thumb-middle" }
local UNDERLINE = [[Interface\Common\UI-TooltipDivider-Transparent]]
local TOGGLE_ATLASES = { { "UI-QuestTrackerButton-Secondary-Collapse", "UI-QuestTrackerButton-Secondary-Expand" } }
local TOGGLE_FILES = { [[Interface\Buttons\UI-MinusButton-Up]], [[Interface\Buttons\UI-PlusButton-Up]] }
local READY_ATLAS, READY_FILE = "QuestTurnin", [[Interface\GossipFrame\ActiveQuestIcon]]
-- OBJECTIVE_TRACKER_COLOR, for clients without the global.
local COLORS = { Header = { 0.75, 0.61, 0 }, Normal = { 0.8, 0.8, 0.8 }, Complete = { 0.6, 0.6, 0.6 }, Ready = { 0.1, 1, 0.1 } }
local EVENTS = {
	"QUEST_LOG_UPDATE", "QUEST_WATCH_LIST_CHANGED", "QUEST_ACCEPTED", "QUEST_REMOVED", "QUEST_TURNED_IN", "UNIT_QUEST_LOG_CHANGED",
	"PLAYER_ENTERING_WORLD", "BAG_UPDATE_COOLDOWN", "FWT_READY", "FWT_SCREEN", "FWT_ENABLED",
}

local api = {}
ns.Quests = api

local function dp(v) return v * TRACKER_W / TRACKER_DP end

local function pass(ok, ...) if ok then return ... end end

local function call(fn, ...)
	if type(fn) ~= "function" then return nil end

	return pass(pcall(fn, ...))
end

local function hasAtlas(name) return C_Texture and C_Texture.GetAtlasInfo and type((call(C_Texture.GetAtlasInfo, name))) == "table" end

local function firstFont(list)
	for i = 1, #list do
		if _G[list[i]] then return list[i] end
	end
end

local function firstAtlas(list)
	for i = 1, #list do
		if hasAtlas(list[i]) then return list[i] end
	end
end

local function color(name)
	local c = OBJECTIVE_TRACKER_COLOR and OBJECTIVE_TRACKER_COLOR[name]
	if type(c) == "table" and c.r then return c.r, c.g, c.b end
	if name == "Ready" and GREEN_FONT_COLOR then return GREEN_FONT_COLOR.r, GREEN_FONT_COLOR.g, GREEN_FONT_COLOR.b end

	return unpack(COLORS[name])
end

-- Quest API adapter --------------------------------------------------------------------------------------------------------
-- quest = { id, index (quest log index), title, level, complete, objectives = { { text, done } }, item = { link, texture } }

local function modern()
	local q = C_QuestLog
	if q and q.GetQuestIDForQuestWatchIndex and q.GetInfo and q.GetLogIndexForQuestID then return q end
end

local function addItem(quest)
	local link, texture, _, showComplete = call(GetQuestLogSpecialItemInfo, quest.index)
	if link and (not quest.complete or showComplete) then quest.item = { link = link, texture = texture } end

	return quest
end

local function modernQuest(q, id)
	local index = call(q.GetLogIndexForQuestID, id)
	local info = index and call(q.GetInfo, index)
	if type(info) ~= "table" or info.isHeader then return nil end

	local objectives = {}
	for _, o in ipairs(call(q.GetQuestObjectives, id) or {}) do
		if type(o) == "table" and o.text and o.text ~= "" then objectives[#objectives + 1] = { text = o.text, done = not not o.finished } end
	end
	local complete = call(q.IsComplete, id) or info.isComplete

	return addItem({ id = id, index = index, title = info.title or "", level = info.level, complete = not not complete, objectives = objectives })
end

local function classicQuest(index)
	local title, level, _, header, _, complete, _, id = call(GetQuestLogTitle, index)
	if not title or header then return nil end

	local objectives = {}
	for i = 1, call(GetNumQuestLeaderBoards, index) or 0 do
		local text, _, done = call(GetQuestLogLeaderBoard, i, index)
		if text and text ~= "" then objectives[#objectives + 1] = { text = text, done = not not done } end
	end

	return addItem({ id = id, index = index, title = title, level = level, complete = complete == 1 or complete == true, objectives = objectives })
end

local function watched()
	local out, q = {}, modern()
	if q then
		for i = 1, call(q.GetNumQuestWatches) or 0 do
			local id = call(q.GetQuestIDForQuestWatchIndex, i)
			out[#out + 1] = id and modernQuest(q, id) or nil
		end
		return out
	end

	for i = 1, call(GetNumQuestWatches) or 0 do
		local index = call(GetQuestIndexForWatch, i)
		out[#out + 1] = index and classicQuest(index) or nil
	end

	return out
end

-- Nothing watched: the log, nearest first when the client reports distances, capped at MAX_LOG.
local function logged()
	local out, q = {}, modern()
	local n = q and call(q.GetNumQuestLogEntries) or call(GetNumQuestLogEntries) or 0
	for index = 1, n do
		local quest
		if q then
			local info = call(q.GetInfo, index)
			local id = type(info) == "table" and not info.isHeader and not info.isHidden and info.questID
			quest = id and modernQuest(q, id)
		else
			quest = classicQuest(index)
		end
		if quest then
			quest.order = #out
			out[#out + 1] = quest
		end
	end
	local distance = q and q.GetDistanceSqToQuest
	if distance then
		for _, quest in ipairs(out) do quest.distance = call(distance, quest.id) or math.huge end
		table.sort(out, function(a, b)
			if a.distance ~= b.distance then return a.distance < b.distance end
			return a.order < b.order
		end)
	end
	for i = #out, MAX_LOG + 1, -1 do out[i] = nil end

	return out
end

function api.List()
	local list = watched()
	if #list > 0 then return list end

	return logged()
end

-- The text a row shows: a title and at most MAX_LINES objective lines, then "...".
function api.Lines(quest)
	local level = tonumber(quest.level)
	local out = { title = (level and level > 0 and ("[" .. level .. "] ") or "") .. (quest.title or ""), rows = {} }
	if quest.complete then
		out.rows[1] = { text = QUEST_WATCH_QUEST_READY or "Ready for turn-in", ready = true }
		return out
	end

	local objectives = quest.objectives or {}
	for i = 1, math.min(#objectives, MAX_LINES) do
		local o = objectives[i]
		out.rows[i] = { text = "- " .. o.text, done = o.done }
	end
	if #objectives > MAX_LINES then out.rows[#out.rows + 1] = { text = "...", more = true } end

	return out
end

local function live() return ns.Session() and ns.On("hud") and ns.On("hudTracker") and ns.On("questBox") end

function api.Open(quest)
	if not quest or InCombatLockdown() then return end
	if QuestMapFrame_OpenToQuestDetails and quest.id then return call(QuestMapFrame_OpenToQuestDetails, quest.id) end
	if QuestLog_OpenToQuest and quest.index then return call(QuestLog_OpenToQuest, quest.index) end

	call(ToggleQuestLog)
end

function api.Untrack(quest)
	if not quest or InCombatLockdown() then return end

	local q = modern()
	if q and q.RemoveQuestWatch and quest.id then call(q.RemoveQuestWatch, quest.id) else call(RemoveQuestWatch, quest.index) end
	api.Schedule()
end

-- Frames -----------------------------------------------------------------------------------------------------------------
api.fonts = { header = firstFont(HEADER_FONTS), line = firstFont(LINE_FONTS) }
api.art = { header = firstAtlas(HEADER_ATLASES), toggle = nil, ready = hasAtlas(READY_ATLAS) and READY_ATLAS or nil }
for _, pair in ipairs(TOGGLE_ATLASES) do
	if not api.art.toggle and hasAtlas(pair[1]) and hasAtlas(pair[2]) then api.art.toggle = pair end
end

local box = CreateFrame("Frame", "ForeverywhereTouchQuests", UIParent)
box:Hide()
api.frame = box
local header = CreateFrame("Button", nil, box)
local scroll = CreateFrame("ScrollFrame", nil, box)
local child = CreateFrame("Frame", nil, scroll)
scroll:SetScrollChild(child)
scroll:EnableMouseWheel(true)
api.header, api.scroll, api.child = header, scroll, child

local function shadow(fs)
	fs:SetShadowOffset(1, -1)
	fs:SetShadowColor(0, 0, 0, 1)
end

-- List lines carry no shadow of their own: the box's one background behind the whole list is the contrast.
local function text(parent, font)
	local fs = parent:CreateFontString(nil, "OVERLAY", font)
	fs:SetShadowOffset(0, 0)
	fs:SetJustifyH("LEFT")
	fs:SetJustifyV("TOP")
	fs:SetWordWrap(true)

	return fs
end

header:SetPoint("TOPLEFT", box, "TOPLEFT", 0, 0)
header:SetPoint("TOPRIGHT", box, "TOPRIGHT", 0, 0)
header:SetHeight(dp(HEADER_DP))
header:RegisterForClicks("LeftButtonUp")
header.art = header:CreateTexture(nil, "BACKGROUND")
if api.art.header then
	header.art:SetAtlas(api.art.header)
	header.art:SetPoint("TOPLEFT", header, "TOPLEFT", -dp(ART_OVERSHOOT_DP), 0)
	header.art:SetPoint("BOTTOMRIGHT", header, "BOTTOMRIGHT", dp(ART_OVERSHOOT_DP), 0)
else
	header.art:SetTexture(UNDERLINE)
	header.art:SetPoint("BOTTOMLEFT", header, "BOTTOMLEFT", 0, 0)
	header.art:SetPoint("BOTTOMRIGHT", header, "BOTTOMRIGHT", 0, 0)
	header.art:SetHeight(dp(4))
end
header.text = header:CreateFontString(nil, "OVERLAY", api.fonts.header)
shadow(header.text)
header.text:SetPoint("LEFT", header, "LEFT", dp(4), 0)
header.toggle = header:CreateTexture(nil, "ARTWORK")
header.toggle:SetSize(dp(TOGGLE_DP), dp(TOGGLE_DP))
header.toggle:SetPoint("RIGHT", header, "RIGHT", -dp(TOGGLE_PAD_DP), 0)
header:SetHitRectInsets(0, 0, -(dp(HIT_DP) - dp(HEADER_DP)) / 2, -(dp(HIT_DP) - dp(HEADER_DP)) / 2)

scroll:SetPoint("TOPLEFT", header, "BOTTOMLEFT", 0, -dp(2))
scroll:SetPoint("TOPRIGHT", header, "BOTTOMRIGHT", 0, -dp(2))

-- The list's touch surface and background, from the header to the last line shown, the gaps between quests included. It takes
-- the mouse so the beacon's hover bit (GetMouseFoci) reads UI anywhere on the list and the app never turns a finger there into
-- a camera drag; the rows and the header sit above it and keep their taps. Not protected: it repaints in combat.
local pad = CreateFrame("Frame", nil, box)
pad:SetFrameLevel(box:GetFrameLevel() or 1)
pad:EnableMouse(true)
pad:SetHitRectInsets(dp(BG_PAD_DP), dp(BG_PAD_DP), dp(BG_PAD_DP), dp(BG_PAD_DP))
api.pad = pad

-- Soft shadow, the spellwheel's (Wheel.lua SHADOW_ATLAS): Blizzard's shop token bloom tinted black, cut into a 9-slice. Its
-- quarter discs are the corners, one centre row or column stretched is each edge, and the middle is flat black at the bloom's
-- centre alpha, so every seam meets at the same value. The falloff reaches SOFT_DP past the pad. A client without that atlas,
-- or questBgFade off, gets a plain dark fill over the pad.
local SOFT_ATLAS, SOFT_DP, SOFT_PEAK = "shop-toast-token-glow", 20, 0.89
-- name = { u0, u1, v0, v1 } in the bloom's own 0..1 space, then the pad corner it hangs off and which way it grows.
local SLICES = {
	tl = { 0, 0.5, 0, 0.5 }, tr = { 0.5, 1, 0, 0.5 }, bl = { 0, 0.5, 0.5, 1 }, br = { 0.5, 1, 0.5, 1 },
	t = { 0.5, 0.5, 0, 0.5 }, b = { 0.5, 0.5, 0.5, 1 }, l = { 0, 0.5, 0.5, 0.5 }, r = { 0.5, 1, 0.5, 0.5 },
}
local bg = { fill = pad:CreateTexture(nil, "BACKGROUND"), slices = {} }
api.bg = bg
bg.fill:SetColorTexture(0, 0, 0, 1)
bg.fill:SetAllPoints(pad)
local f = dp(SOFT_DP)
for name in pairs(SLICES) do bg.slices[name] = pad:CreateTexture(nil, "BACKGROUND") end
local sl = bg.slices
sl.tl:SetPoint("BOTTOMRIGHT", pad, "TOPLEFT")
sl.tr:SetPoint("BOTTOMLEFT", pad, "TOPRIGHT")
sl.bl:SetPoint("TOPRIGHT", pad, "BOTTOMLEFT")
sl.br:SetPoint("TOPLEFT", pad, "BOTTOMRIGHT")
for _, name in ipairs({ "tl", "tr", "bl", "br" }) do sl[name]:SetSize(f, f) end
sl.t:SetPoint("BOTTOMLEFT", pad, "TOPLEFT")
sl.t:SetPoint("BOTTOMRIGHT", pad, "TOPRIGHT")
sl.t:SetHeight(f)
sl.b:SetPoint("TOPLEFT", pad, "BOTTOMLEFT")
sl.b:SetPoint("TOPRIGHT", pad, "BOTTOMRIGHT")
sl.b:SetHeight(f)
sl.l:SetPoint("TOPRIGHT", pad, "TOPLEFT")
sl.l:SetPoint("BOTTOMRIGHT", pad, "BOTTOMLEFT")
sl.l:SetWidth(f)
sl.r:SetPoint("TOPLEFT", pad, "TOPRIGHT")
sl.r:SetPoint("BOTTOMLEFT", pad, "BOTTOMRIGHT")
sl.r:SetWidth(f)

-- The atlas is a region of a larger file: each slice gets the file and its share of the atlas' own texcoords.
local sliced = false
local function softReady()
	if sliced then return true end

	local info = C_Texture and C_Texture.GetAtlasInfo and C_Texture.GetAtlasInfo(SOFT_ATLAS)
	local file = info and (info.file or info.filename)
	if not file then return false end

	local L, R, T, B = info.leftTexCoord or 0, info.rightTexCoord or 1, info.topTexCoord or 0, info.bottomTexCoord or 1
	for name, uv in pairs(SLICES) do
		local t = sl[name]
		t:SetTexture(file)
		t:SetTexCoord(L + (R - L) * uv[1], L + (R - L) * uv[2], T + (B - T) * uv[3], T + (B - T) * uv[4])
		t:SetVertexColor(0, 0, 0)
	end
	sliced = true
	return true
end

-- questBg: the background's opacity, 0 hides it (the touch surface stays); questBgFade off: a plain box, no soft edges.
function api.PaintBg()
	local alpha = math.max(0, math.min(1, tonumber(ns.Get and ns.Get("questBg")) or 0.35))
	local soft = alpha > 0 and not (ns.Get and ns.Get("questBgFade") == false) and softReady()
	pad:SetAlpha(alpha)
	bg.fill:SetAlpha(soft and SOFT_PEAK or 1)
	bg.fill:SetShown(alpha > 0)
	for _, t in pairs(sl) do t:SetShown(soft) end
end

local rows, items, bounds = {}, {}, {}
api.rows, api.items = rows, items
local placed, pending = false, false
local pressAt, moved, drag = 0, false, nil

local function collapsed() return not not (ns.char and ns.char.questsCollapsed) end

-- ponytail: one item button ever made locks rows and scrolling in combat for the session; per-row protection tracking would lift it.
local function locked() return #items > 0 and InCombatLockdown() end

local function paintToggle()
	local i = collapsed() and 2 or 1
	if api.art.toggle then header.toggle:SetAtlas(api.art.toggle[i]) else header.toggle:SetTexture(TOGGLE_FILES[i]) end
end

local function paintHeader(n)
	header.text:SetText((TRACKER_HEADER_QUESTS or QUESTS_LABEL or "Quests") .. " · " .. n)
	paintToggle()
end

local function paintTitle(row, pressed)
	if pressed then return row.title:SetTextColor(1, 1, 1) end

	local level = row.quest and tonumber(row.quest.level)
	local c = level and GetQuestDifficultyColor and call(GetQuestDifficultyColor, level)
	if type(c) == "table" and c.r then return row.title:SetTextColor(c.r, c.g, c.b) end

	row.title:SetTextColor(color("Header"))
end

local function onRowDown(row)
	pressAt, moved = GetTime(), false
	paintTitle(row, true)
end

local function onRowUp(row, button)
	paintTitle(row)
	if moved then return end
	if button == "RightButton" or GetTime() - pressAt >= LONG_PRESS then return api.Untrack(row.quest) end

	api.Open(row.quest)
end

local function rowAt(i)
	if rows[i] then return rows[i] end

	local row = CreateFrame("Button", nil, child)
	row:EnableMouse(true)
	row.icon = row:CreateTexture(nil, "ARTWORK")
	row.icon:SetSize(dp(ICON_DP), dp(ICON_DP))
	row.icon:SetPoint("TOPLEFT", row, "TOPLEFT", 0, 0)
	if api.art.ready then row.icon:SetAtlas(api.art.ready) else row.icon:SetTexture(READY_FILE) end
	row.title = text(row, api.fonts.line)
	row.lines = {}
	for n = 1, MAX_LINES + 1 do row.lines[n] = text(row, api.fonts.line) end
	row:SetScript("OnMouseDown", onRowDown)
	row:SetScript("OnMouseUp", onRowUp)
	rows[i] = row

	return row
end

-- Out of combat: sizes, anchors and shown state too. In combat (texts = true) only SetText/SetTextColor, on the lines the row
-- already shows. Returns the content height.
local function paintRow(row, quest, width, texts)
	local spec = api.Lines(quest)
	row.quest = quest
	if not texts then
		row.icon:SetShown(quest.complete)
		row.title:SetWidth(width)
		row.title:SetPoint("TOPLEFT", row, "TOPLEFT", dp(ICON_DP), 0)
	end
	row.title:SetText(spec.title)
	paintTitle(row)
	local h = row.title:GetStringHeight() or 0
	for n, fs in ipairs(row.lines) do
		local line = spec.rows[n]
		if not texts then fs:SetShown(not not line) end
		if line and (not texts or fs:IsShown()) then
			if not texts then
				fs:SetWidth(width)
				fs:SetPoint("TOPLEFT", row, "TOPLEFT", dp(ICON_DP), -(h + dp(1)))
			end
			fs:SetText(line.text)
			fs:SetTextColor(color(line.ready and "Ready" or line.done and "Complete" or "Normal"))
			h = h + dp(1) + (fs:GetStringHeight() or 0)
		end
	end

	return h
end

local function paintCooldown(button, quest)
	local start, duration, enable = call(GetQuestLogSpecialItemCooldown, quest.index)
	-- Secret in combat: Slot.SetCooldown never compares them (CooldownFrame_Set from here would).
	if ns.Slot then return ns.Slot.SetCooldown(button.cooldown, start, duration, enable) end
	if start and CooldownFrame_Set then call(CooldownFrame_Set, button.cooldown, start, duration, enable) end
end

local function itemButton(i)
	if items[i] then return items[i] end

	local d = dp(ITEM_DP)
	local button = CreateFrame("Button", "ForeverywhereTouchQuestItem" .. i, child, "SecureActionButtonTemplate")
	-- Pooled buttons can land on rows made after them; above every row, a tap reaches the item, not the row.
	button:SetFrameLevel(child:GetFrameLevel() + 3)
	-- On release (Slotless.Release): scrolling the list with a finger that lands on an item must not use it.
	button:RegisterForClicks("LeftButtonUp")
	button:SetAttribute("useOnKeyDown", false)
	button:SetAttribute("type", "item")
	button:SetSize(d, d)
	button.icon = button:CreateTexture(nil, "ARTWORK")
	button.icon:SetAllPoints(button)
	button.icon:SetTexCoord(ICON_CROP, 1 - ICON_CROP, ICON_CROP, 1 - ICON_CROP)
	local mask = button:CreateMaskTexture()
	mask:SetTexture(MASK, "CLAMPTOBLACKADDITIVE", "CLAMPTOBLACKADDITIVE")
	mask:SetAllPoints(button.icon)
	button.icon:AddMaskTexture(mask)
	button.cooldown = CreateFrame("Cooldown", nil, button, "CooldownFrameTemplate")
	button.cooldown:SetAllPoints(button)
	if button.cooldown.SetSwipeTexture then button.cooldown:SetSwipeTexture(MASK) end
	if button.cooldown.SetUseCircularEdge then button.cooldown:SetUseCircularEdge(true) end
	button.ring = button:CreateTexture(nil, "OVERLAY", nil, 7)
	button.ring:SetAtlas(RING)
	button.ring:SetPoint("CENTER")
	button.ring:SetSize(d * RING_SCALE, d * RING_SCALE)
	items[i] = button

	return button
end

-- Room under the header, in box units.
local function avail() return math.max(0, (box:GetHeight() or 0) - dp(HEADER_DP) - dp(2)) end

local function maxScroll() return math.max(0, (child:GetHeight() or 0) - avail()) end

-- Header to the last line shown, a folded list to the header. The scroll view ends on a whole quest, so its height changes
-- with every scroll step: a list that scrolls keeps the background on the whole room instead, or its bottom edge jumps.
local function fitPad()
	pad:ClearAllPoints()
	pad:SetPoint("TOPLEFT", box, "TOPLEFT", -dp(BG_PAD_DP), dp(BG_PAD_DP))
	if not scroll:IsShown() then return pad:SetPoint("BOTTOMRIGHT", header, "BOTTOMRIGHT", dp(BG_PAD_DP), -dp(BG_PAD_DP)) end
	if maxScroll() > 0 then return pad:SetPoint("BOTTOMRIGHT", scroll, "TOPRIGHT", dp(BG_PAD_DP), -avail() - dp(BG_PAD_DP)) end

	pad:SetPoint("BOTTOMRIGHT", scroll, "BOTTOMRIGHT", dp(BG_PAD_DP), -dp(BG_PAD_DP))
end

-- Scrollbar: textures on a mouse-less strip, so they repaint in combat. Drag is polled in OnUpdate like the list drag.
local strip = CreateFrame("Frame", nil, box)
local track, thumb = strip:CreateTexture(nil, "ARTWORK"), strip:CreateTexture(nil, "OVERLAY")
api.bar = { strip = strip, track = track, thumb = thumb }
for _, t in ipairs({ { track, "track", 0.5, 0.35 }, { thumb, "thumb", 0.9, 0.75 } }) do
	if hasAtlas(BAR_ATLASES[t[2]]) then t[1]:SetAtlas(BAR_ATLASES[t[2]]) else t[1]:SetColorTexture(t[3], t[3], t[3], t[4] * (t[2] == "track" and 0.4 or 1)) end
end
strip:SetWidth(dp(BAR_DP))
strip:SetPoint("TOPRIGHT", header, "BOTTOMRIGHT", 0, -dp(2))
track:SetAllPoints(strip)
thumb:SetPoint("TOPLEFT", strip, "TOPLEFT", 0, 0)
thumb:SetWidth(dp(BAR_DP))

local function thumbSpan()
	local room, content = avail(), child:GetHeight() or 0
	local size = math.min(room, math.max(dp(MIN_THUMB_DP), content > 0 and room * room / content or room))

	return size, room - size
end

function api.PaintBar()
	local more = maxScroll() > 0 and not collapsed()
	strip:SetShown(more)
	if not more then return end

	local size, travel = thumbSpan()
	strip:SetHeight(avail())
	thumb:SetHeight(size)
	thumb:ClearAllPoints()
	thumb:SetPoint("TOPLEFT", strip, "TOPLEFT", 0, -(scroll:GetVerticalScroll() or 0) / maxScroll() * travel)
end

-- The tallest view from y that ends on a row's bottom edge. A row taller than the room is cut, there is nothing else to show.
local function wholeHeight(y)
	local room, best = avail(), nil
	for i = 1, #bounds do
		local bottom = bounds[i]
		if bottom <= y + room + 0.01 and bottom > y + 0.01 then best = bottom end
	end

	return best and best - y or room
end

function api.ScrollTo(y)
	if locked() then return end

	y = math.max(0, math.min(y, maxScroll()))
	scroll:SetVerticalScroll(y)
	scroll:SetHeight(wholeHeight(y))
	api.PaintBar()
end

local function layout(list)
	local w = dp(W_DP - BAR_DP)
	local fold = collapsed()
	scroll:SetShown(not fold)
	local y, used = 0, 0
	for i = #bounds, 1, -1 do bounds[i] = nil end
	for i, quest in ipairs(fold and {} or list) do
		local row = rowAt(i)
		local button = quest.item and used < MAX_ITEMS and itemButton(used + 1)
		row.textW = w - dp(ICON_DP) - (button and dp(ITEM_DP + 4) or 0)
		local h = math.max(paintRow(row, quest, row.textW), dp(ROW_DP))
		row:ClearAllPoints()
		row:SetPoint("TOPLEFT", child, "TOPLEFT", 0, -y)
		row:SetSize(w, h)
		row:Show()
		row.item = button or nil
		if button then
			used = used + 1
			local id = tostring(quest.item.link):match("item:(%d+)")
			button:SetAttribute("item", id and ("item:" .. id) or quest.item.link)
			button.icon:SetTexture(quest.item.texture)
			button:ClearAllPoints()
			button:SetPoint("TOPRIGHT", row, "TOPRIGHT", 0, 0)
			button:Show()
			paintCooldown(button, quest)
		end
		bounds[#bounds + 1] = y + h
		y = y + h + dp(GAP_DP)
	end
	for i = (fold and 0 or #list) + 1, #rows do
		rows[i]:Hide()
		rows[i].quest, rows[i].item = nil, nil
	end
	for i = used + 1, #items do
		items[i]:Hide()
		items[i]:ClearAllPoints()
		items[i]:SetAttribute("item", nil)
	end
	child:SetSize(w, math.max(y - (#bounds > 0 and dp(GAP_DP) or 0), 1))
	api.ScrollTo(scroll:GetVerticalScroll() or 0)
	fitPad()
	api.PaintBg()
end

-- In combat with an item button around: repaint the rows that still show the same quest, the rest after combat.
local function repaint(list)
	for i, row in ipairs(rows) do
		local quest = list[i]
		if row.quest and quest and row.quest.id == quest.id then
			paintRow(row, quest, row.textW, true)
			if row.item then paintCooldown(row.item, quest) end
		end
	end
end

function api.Build()
	pending = false
	if not placed then return end

	local list = api.List()
	paintHeader(#list)
	if not InCombatLockdown() then return layout(list) end

	repaint(list)
	ns.AfterCombat("quests:build", api.Build)
end

function api.Schedule()
	if pending then return end

	pending = true
	if C_Timer and C_Timer.After then return C_Timer.After(THROTTLE, api.Build) end

	api.Build()
end

-- Hud.lua calls this out of combat from applyChrome: a rect places and shows the box, nil hides it.
function api.Place(rect)
	if InCombatLockdown() then return ns.AfterCombat("quests:place", function() api.Place(rect) end) end
	if not rect then
		placed = false
		if UnregisterStateDriver then UnregisterStateDriver(box, "visibility") end
		return box:Hide()
	end

	local s = ns.Dp(TRACKER_DP) / TRACKER_W
	box:SetScale(s)
	box:ClearAllPoints()
	box:SetPoint("TOPLEFT", UIParent, "TOPLEFT", rect.l / s, -rect.t / s)
	box:SetSize(dp(W_DP), rect.h / s)
	box:Show()
	placed = true
	api.Build()
end

header:SetScript("OnClick", function()
	if ns.char then ns.char.questsCollapsed = not collapsed() end
	paintToggle()
	api.Build()
end)

scroll:SetScript("OnMouseWheel", function(_, delta) api.ScrollTo((scroll:GetVerticalScroll() or 0) - (delta or 0) * dp(WHEEL_DP)) end)

local function cursorY()
	local _, y = GetCursorPosition()
	local scale = UIParent:GetEffectiveScale() or 1

	return y / (scale ~= 0 and scale or 1)
end

-- Drag polls the button state, so a tap still reaches the row under it; the drag starts after DRAG_SLOP UIParent units.
function api.OnUpdate()
	if ns.EditModeOpen and ns.EditModeOpen() or not live() then return ns.HudChrome and ns.HudChrome() end

	local down = IsMouseButtonDown and IsMouseButtonDown("LeftButton")
	if not (down and (drag or scroll:IsMouseOver())) then drag = nil return end

	local y = cursorY()
	if drag and drag.bar or not drag and strip:IsShown() and strip:IsMouseOver() then
		if not drag then drag = { bar = true, y = y, from = scroll:GetVerticalScroll() or 0 } end

		local _, travel = thumbSpan()
		if travel > 0 then api.ScrollTo(drag.from + (drag.y - y) / (box:GetScale() or 1) / travel * maxScroll()) end
		return
	end
	if not drag then
		drag = { y = y, from = scroll:GetVerticalScroll() or 0 }
		return
	end
	if not moved and math.abs(y - drag.y) < DRAG_SLOP then return end

	moved = true
	api.ScrollTo(drag.from + (y - drag.y) / (box:GetScale() or 1))
end
box:SetScript("OnUpdate", api.OnUpdate)

-- Our Edit Mode: Visible, the background's opacity (the panel's slider) and its faded edges. The box stays in the left column
-- under the party frames, so it does not move or scale.
api.def = ns.Element({
	id = "quests", name = "Quest box", frame = box, default = {}, fixed = "Position follows the left column.",
	setting = { key = "questBg", label = "Background" }, option = { key = "questBgFade", label = "Faded edges" },
	resets = { "questBg", "questBgFade" },
	apply = function() if ns.HudChrome then ns.HudChrome() end end,
})

for _, event in ipairs(EVENTS) do ns.Listen(event, api.Schedule) end
ns.Listen("FWT_SETTING", function(key)
	if key == "questBox" and ns.HudChrome then ns.HudChrome() end
	if key == "questBg" or key == "questBgFade" then api.PaintBg() end
end)
