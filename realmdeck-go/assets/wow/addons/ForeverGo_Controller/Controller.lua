local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- ForeverGo_Controller: ForeverGo loads it instead of ForeverGo_Touch in controller (and desktop) mode. A touch-mode hook or
-- move of a Blizzard frame taints Edit Mode and the gamepad UI, so nothing here hooks, moves or reads one, and nothing calls
-- C_EditMode. Its one feature is a small Edit Mode for the app's voice button (mic): our own mover over its rect, nudge arrows
-- (the gamepad cursor clicks, it does not drag well), Save and Cancel. Frames are built at the first Open.
-- Save writes ForeverGoDB.keys.MIC with a rising stamp, as ForeverGo_Touch's Edit Mode does (Buttons.lua api.saveKey). The app
-- reads it from SavedVariables, which the client writes only on a reload, so Save also asks for one (ns.saveWanted).

local KEY, LABEL = "MIC", "Voice"
local SCALE_STEP = 0.1
local STEP, BAR_W, BAR_H, BTN_W, BTN_H, GAP = 4, 300, 27, 44, 20, 5
local FILL = { 0.29, 0.64, 1, 0.45 }

local PadEdit = {}
ns.PadEdit = PadEdit

local mover, bar, entry, place
local open = false

local function round(v) return math.floor(v * 10 + 0.5) / 10 end

local function appEntry()
	for _, e in ipairs(type(ns.app.keys) == "table" and ns.app.keys or {}) do
		if e.key == KEY and tonumber(e.size) and type(e.point) == "string" then return e end
	end
end

-- The place the app has not applied yet (a newer stamp than Settings.lua keysStamp), else the app's own.
local function currentPlace(e)
	local saved = ns.db and ns.db.keys
	local pending = type(saved) == "table" and (tonumber(saved.stamp) or 0) > (tonumber(ns.app.keysStamp) or 0) and saved[KEY]
	local t = type(pending) == "table" and pending or e

	return { point = t.point or e.point, x = tonumber(t.x) or 0, y = tonumber(t.y) or 0, scale = tonumber(t.scale) or 1, visible = t.visible ~= false }
end

local function size(p) return ns.Dp(tonumber(entry.size)) * p.scale, ns.Dp(tonumber(entry.height) or tonumber(entry.size)) * p.scale end

-- Top-left (UIParent units) of the place's rect; x, y are dp toward the screen centre from its point (ns.Element terms).
function PadEdit.ScreenRect(p, w, h)
	local W, H = ns.Screen()
	local x, y = ns.Dp(p.x), ns.Dp(p.y)
	local l = p.point:find("LEFT") and x or p.point:find("RIGHT") and W - x - w or W / 2 + x - w / 2
	local t = p.point:find("TOP") and y or p.point:find("BOTTOM") and H - y - h or H / 2 - y - h / 2

	return l, t
end

-- Back to a place on the same point.
function PadEdit.PlaceAt(p, l, t, w, h)
	local W, H = ns.Screen()
	local x = p.point:find("LEFT") and l or p.point:find("RIGHT") and W - l - w or l + w / 2 - W / 2
	local y = p.point:find("TOP") and t or p.point:find("BOTTOM") and H - t - h or H / 2 - t - h / 2
	local unit = ns.Dp(1)

	return { point = p.point, x = round(x / unit), y = round(y / unit), scale = p.scale, visible = p.visible }
end

local function put()
	local w, h = size(place)
	local l, t = PadEdit.ScreenRect(place, w, h)
	mover:SetSize(w, h)
	mover:ClearAllPoints()
	mover:SetPoint("TOPLEFT", UIParent, "TOPLEFT", l, -t)
end

local function fromMover()
	local w, h = size(place)
	local _, H = ns.Screen()
	local l, top = mover:GetLeft(), mover:GetTop()
	if not (l and top) then return end

	place = PadEdit.PlaceAt(place, l, H - top, w, h)
	put()
end

local function nudge(dx, dy)
	local w, h = size(place)
	local W, H = ns.Screen()
	local l, t = PadEdit.ScreenRect(place, w, h)
	l = math.max(0, math.min(W - w, l + ns.Dp(dx)))
	t = math.max(0, math.min(H - h, t + ns.Dp(dy)))
	place = PadEdit.PlaceAt(place, l, t, w, h)
	put()
end

-- The app clamps the scale to the same range (TouchLayoutStore.scaleRange); Settings.lua sends it as minScale/maxScale.
local function resize(d)
	local lo, hi = tonumber(entry.minScale) or 0.5, tonumber(entry.maxScale) or 2
	place.scale = math.max(lo, math.min(hi, round(place.scale + d)))
	put()
end

local function button(text, x, w, onClick)
	local b = CreateFrame("Button", nil, bar, "UIPanelButtonTemplate")
	b:SetSize(ns.Dp(w), ns.Dp(BTN_H))
	b:SetPoint("LEFT", bar, "LEFT", ns.Dp(x), 0)
	b:SetText(text)
	b:SetScript("OnClick", onClick)

	return b
end

local function build()
	mover = CreateFrame("Button", "ForeverGoPadEditMover", UIParent)
	mover:SetFrameStrata("DIALOG")
	mover:SetMovable(true)
	mover:SetClampedToScreen(true)
	mover:EnableMouse(true)
	mover:RegisterForDrag("LeftButton")
	mover:SetScript("OnDragStart", function(self) self:StartMoving() end)
	mover:SetScript("OnDragStop", function(self) self:StopMovingOrSizing() fromMover() end)
	local fill = mover:CreateTexture(nil, "BACKGROUND")
	fill:SetAllPoints()
	fill:SetColorTexture(FILL[1], FILL[2], FILL[3], FILL[4])
	local label = mover:CreateFontString(nil, "OVERLAY", "GameFontHighlight")
	label:SetPoint("CENTER")
	label:SetText(LABEL)

	bar = CreateFrame("Frame", "ForeverGoPadEditBar", UIParent)
	bar:SetFrameStrata("DIALOG")
	bar:SetSize(ns.Dp(BAR_W), ns.Dp(BAR_H))
	bar:SetPoint("TOP", UIParent, "TOP", 0, -ns.Dp(GAP))
	local back = bar:CreateTexture(nil, "BACKGROUND")
	back:SetAllPoints()
	back:SetColorTexture(0, 0, 0, 0.7)

	local x = GAP
	for _, arrow in ipairs({ { "<", -STEP, 0 }, { ">", STEP, 0 }, { "^", 0, -STEP }, { "v", 0, STEP } }) do
		button(arrow[1], x, BTN_W / 2, function() nudge(arrow[2], arrow[3]) end)
		x = x + BTN_W / 2 + GAP
	end
	button("-", x, BTN_W / 2, function() resize(-SCALE_STEP) end)
	button("+", x + BTN_W / 2 + GAP, BTN_W / 2, function() resize(SCALE_STEP) end)
	button(SAVE or "Save", BAR_W - 2 * (BTN_W + GAP), BTN_W, PadEdit.Save)
	button(CANCEL or "Cancel", BAR_W - BTN_W - GAP, BTN_W, PadEdit.Close)
end

function PadEdit.IsOpen() return open end

function PadEdit.Open()
	if open then return end

	entry = appEntry()
	if not entry then return ns.Print("The voice button is off in the app.") end

	if not mover then build() end
	place = currentPlace(entry)
	put()
	mover:Show()
	bar:Show()
	open = true
	-- Beacon bit 4: the app hides its own voice button while this mover stands in for it.
	ns.Fire("FWT_EDIT", true)
end

function PadEdit.Close()
	if not open then return end

	open = false
	mover:Hide()
	bar:Hide()
	ns.Fire("FWT_EDIT", false)
end

function PadEdit.Toggle()
	if open then return PadEdit.Close() end

	PadEdit.Open()
end

function PadEdit.Save()
	local db = ns.db
	if not (open and db) then return end

	local saved = type(db.keys) == "table" and db.keys or {}
	saved.stamp = math.max(tonumber(saved.stamp) or 0, tonumber(ns.app.keysStamp) or 0) + 1
	saved[KEY] = place
	db.keys = saved
	ns.Dirty(true)
	ns.saveWanted = true
	ns.UpdateReload()
	PadEdit.Close()
end
