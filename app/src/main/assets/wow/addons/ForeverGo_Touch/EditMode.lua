local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- In-game HUD Edit Mode over ns.Elements(): grid, drag to move, scale, hide, Reset Position, Undo / Cancel / Save / Exit,
-- one layout per character, a draft when combat starts. Knows nothing about modules: every element is a ns.Element def.
-- Patterns: Blizzard_EditMode (EditModeGridMixin lines from the centre, EditModeSystemSelectionLayout nine-slice kits
-- "editmode-actionbar-highlight" / "-selected", EditModeSystemSettingsDialog = DialogBorderTranslucentTemplate + UIPanelCloseButton +
-- MinimalSliderWithSteppersTemplate); EditModeExpanded/MoveAny: unprotected selection frames over the real frame, the real
-- frame is only ever moved through ns.SetPlace (AfterCombat). Movers sit at HIGH strata so Blizzard windows (DIALOG) stay usable.
-- The hub's Layout page starts a session and closes the hub; the top bar's Save and Cancel start a fresh session in place, Exit
-- (or Escape) ends it and reopens the Layout page, or runs the back function Enter was given (the spellbook reopens itself).
-- Unsaved work at Exit or combat becomes the draft the next Enter resumes.

local EM = {}
ns.EditMode = EM

local MAX_UNDO, SLOP, FALLBACK, MIN_SIDE, COALESCE, MOVER_LEVEL = 50, 8, 64, 24, 0.8, 20
local GRID_TOUCH, GRID_DESKTOP = 20, 32
-- dp, half the approved mock's 1664 x 768 px: the top bar (600 x 54 px) and the element panel (340 x 420 px at 18, 80).
local BAR_W, BAR_H, BAR_TOP, BAR_PAD, BTN_W, BTN_H, BTN_GAP = 300, 27, 5, 5, 40, 20, 5
local PANEL_X, PANEL_Y, PANEL_W, PANEL_H, PANEL_PAD = 9, 40, 170, 210, 9
-- MinimalSliderWithSteppersTemplate, in its own units: the value label starts 25 right of the bar and the frame ends 19 past it,
-- so the label hangs 6 + its width out of the frame; 36 fits "200%" in GameFontNormal. Steppers get a 40 dp tap target.
local SLIDER_VALUE_ROOM, STEP_HIT = 42, 40
local KIT_IDLE, KIT_SELECTED = "editmode-actionbar-highlight", "editmode-actionbar-selected"
local COMBAT_MSG = "You can't edit the HUD in combat."
local DRAFT_MSG = "Unsaved layout kept: tap Edit Mode to finish it."
local REMOVE_NOTE = "Remove is only for quick buttons."
local SELECTION_LAYOUT = {
	TopRightCorner = { atlas = "%s-NineSlice-Corner", mirrorLayout = true, x = 8, y = 8 },
	TopLeftCorner = { atlas = "%s-NineSlice-Corner", mirrorLayout = true, x = -8, y = 8 },
	BottomLeftCorner = { atlas = "%s-NineSlice-Corner", mirrorLayout = true, x = -8, y = -8 },
	BottomRightCorner = { atlas = "%s-NineSlice-Corner", mirrorLayout = true, x = 8, y = -8 },
	TopEdge = { atlas = "_%s-NineSlice-EdgeTop" },
	BottomEdge = { atlas = "_%s-NineSlice-EdgeBottom" },
	LeftEdge = { atlas = "!%s-NineSlice-EdgeLeft" },
	RightEdge = { atlas = "!%s-NineSlice-EdgeRight" },
	Center = { atlas = "%s-NineSlice-Center", x = -8, y = 8, x1 = 8, y1 = -8 },
}
-- Colours from the spec (part 3.1): minor / every 4th / centre.
local LINE_MINOR, LINE_MAJOR, LINE_CENTER = { 1, 1, 1, 0.07 }, { 1, 1, 1, 0.14 }, { 0.29, 0.64, 1, 0.45 }

local S = { undo = {}, movers = {}, lines = {} }
local ui

local function copy(t)
	if type(t) ~= "table" then return t end

	local out = {}
	for k, v in pairs(t) do out[k] = v end

	return out
end

local function snapshotLayout()
	local out = {}
	for id, place in pairs(ns.char.layout) do out[id] = copy(place) end

	return out
end

local function samePlace(a, b)
	if type(a) ~= "table" or type(b) ~= "table" then return a == b end

	return a.link == b.link and a.point == b.point and a.x == b.x and a.y == b.y and a.scale == b.scale and a.visible == b.visible
end

-- The draft holds only what the session changed (false = reset to default) and each id's place before it. Places changed
-- outside Edit Mode since (the hub's Buttons page, quick buttons added or removed) no longer match that base, and win.
local function draftOf()
	local layout, base, any = {}, {}, false
	local snapshot = S.snapshot or {}
	local ids = {}
	for id in pairs(snapshot) do ids[id] = true end
	for id in pairs(ns.char.layout) do ids[id] = true end
	for id in pairs(ids) do
		local now = ns.char.layout[id]
		if not samePlace(snapshot[id], now) then
			layout[id], base[id], any = copy(now) or false, copy(snapshot[id]) or false, true
		end
	end

	return any and { layout = layout, base = base, t = time() } or nil
end

local function dropDraft()
	if ns.char.draft ~= nil then ns.Dirty(true) end
	ns.char.draft = nil
end

local function round(v) return math.floor(v * 10 + 0.5) / 10 end

local function setRaw(id, place)
	if place then return ns.SetPlace(id, place) end

	if ns.char.layout[id] ~= nil then ns.Dirty(true) end
	ns.char.layout[id] = nil
	ns.Fire("FWT_LAYOUT", id)
end

local function make(kind, parent, template)
	local ok, frame = pcall(CreateFrame, kind, nil, parent, template)
	if ok then return frame end

	return CreateFrame(kind, nil, parent)
end

-- Blizzard's red menu button (the Game Menu's), the stock panel button when the client lacks it.
local function redButton(parent, text, width, height, onClick)
	local ok, button = pcall(CreateFrame, "Button", nil, parent, "GameMenuButtonTemplate")
	if not ok then button = make("Button", parent, "UIPanelButtonTemplate") end
	button:SetSize(width, height)
	if _G.GameFontNormalLarge and button.SetNormalFontObject then button:SetNormalFontObject(_G.GameFontNormalLarge) end
	button:SetText(text)
	button:SetScript("OnClick", onClick)

	return button
end

-- Pure geometry (UIParent units, from the top-left). Point = nearest of the 9 screen points by thirds; x, y follow ns.Element's
-- rule: toward the screen centre from the anchor corner (plain right / up on a centred axis).
function EM.Anchor(l, t, r, b, W, H)
	local cx, cy = (l + r) / 2, (t + b) / 2
	local col = cx < W / 3 and "LEFT" or cx > W * 2 / 3 and "RIGHT" or ""
	local row = cy < H / 3 and "TOP" or cy > H * 2 / 3 and "BOTTOM" or ""
	local x = col == "LEFT" and l or col == "RIGHT" and W - r or cx - W / 2
	local y = row == "TOP" and t or row == "BOTTOM" and H - b or H / 2 - cy
	local point = row .. col

	return point == "" and "CENTER" or point, x, y
end

function EM.RectOf(point, x, y, w, h, W, H)
	local l = point:find("LEFT") and x or point:find("RIGHT") and W - x - w or W / 2 + x - w / 2
	local t = point:find("TOP") and y or point:find("BOTTOM") and H - y - h or H / 2 - y - h / 2

	return l, t
end

function EM.Clamp(l, t, w, h, W, H) return math.max(0, math.min(l, W - w)), math.max(0, math.min(t, H - h)) end

local function elementRect(def)
	local l, t, r, b = ns.Rect(def.id)
	if l and t and r and b and r > l and b > t then return l, t, math.max(r - l, MIN_SIDE), math.max(b - t, MIN_SIDE) end

	-- Hidden frames have no rect, and a 0,0 rect is truthy. The size set by apply still keeps neighbours apart;
	-- FALLBACK is only until that size exists. A shared 64 would overlap the 53 dp panel row and block drags.
	local frame = def.frame
	local w = frame and frame.GetWidth and frame:GetWidth() or 0
	local h = frame and frame.GetHeight and frame:GetHeight() or 0
	if not w or w < MIN_SIDE then w = FALLBACK end
	if not h or h < MIN_SIDE then h = FALLBACK end
	local W, H = ns.Screen()
	local place = ns.Place(def.id)
	if place.link and ns.Link then
		local l, t = ns.Link.Rect(place, w, h, def.linkPoint)
		return l, t, w, h
	end
	local x, y = EM.RectOf(place.point or "CENTER", ns.Dp(place.x or 0), ns.Dp(place.y or 0), w, h, W, H)

	return x, y, w, h
end

local function isHidden(def) return ns.Place(def.id).visible == false end

local function shownInEdit(def)
	if not def.frame then return false end
	if not def.removable then return true end

	return def.frame:IsShown() or isHidden(def)
end

local function layoutMover(m, l, t, w, h)
	m:ClearAllPoints()
	m:SetPoint("TOPLEFT", UIParent, "TOPLEFT", l, -t)
	m:SetSize(w, h)
	m.area = w * h
end

local function styleMover(m)
	local selected = S.selected == m.def.id
	m.sel:SetKit(selected and KIT_SELECTED or KIT_IDLE)
	m:SetAlpha(isHidden(m.def) and 0.45 or 1)
	m.label:SetText((m.def.name or m.def.id) .. (isHidden(m.def) and " (hidden)" or ""))
	m:SetFrameLevel(m.level or MOVER_LEVEL)
end

-- Smaller boxes stack higher, whatever is selected, so a tap always reaches the smallest element under the finger.
function EM.Levels(movers)
	local list = {}
	for _, m in pairs(movers) do list[#list + 1] = m end
	table.sort(list, function(a, b)
		if (a.area or 0) ~= (b.area or 0) then return (a.area or 0) > (b.area or 0) end

		return a.def.id < b.def.id
	end)
	for i, m in ipairs(list) do m.level = MOVER_LEVEL + i end
end

local function restack()
	EM.Levels(S.movers)
	for _, m in pairs(S.movers) do styleMover(m) end
end

local function syncMover(def, clamp)
	local m = S.movers[def.id]
	if not m then return end

	local l, t, w, h = elementRect(def)
	local W, H = ns.Screen()
	if clamp then
		local cl, ct = EM.Clamp(l, t, w, h, W, H)
		if cl ~= l or ct ~= t then return EM.MoveTo(def.id, cl, ct) end
	end

	layoutMover(m, l, t, w, h)
	m.label:SetWidth(math.max(w, 40))
	restack()
end

local function defOf(id)
	for _, def in ipairs(ns.Elements()) do
		if def.id == id then return def end
	end
end

-- The top bar's enabled states.
local function notify()
	if not ui then return end

	local dirty = EM.IsDirty()
	ui.cancel:SetEnabled(dirty)
	ui.undo:SetEnabled(EM.CanUndo())
	ui.save:SetEnabled(dirty)
end

-- The panel sits on the left; it moves right while the selected element sits more under it than under the right one.
function EM.SideFor(l, w, W, reserve)
	local under, opposite = reserve - l, l + w - (W - reserve)

	return under > 0 and under > opposite and "right" or "left"
end

-- Undo -----------------------------------------------------------------------------------------------------------------------

local function push(id, kind)
	local now = GetTime()
	local last = S.undo[#S.undo]
	S.dirty = true
	if kind == "scale" and last and last.id == id and last.kind == kind and now - last.t < COALESCE then
		last.t = now
		return
	end

	S.undo[#S.undo + 1] = { id = id, kind = kind, t = now, before = copy(ns.char.layout[id]) or false }
	if #S.undo > MAX_UNDO then
		table.remove(S.undo, 1)
		S.trimmed = true
	end
	notify()
end

function EM.Undo()
	if not S.open then return end

	local step = table.remove(S.undo)
	if not step then return end

	setRaw(step.id, step.before or nil)
	S.dirty = #S.undo > 0 or S.trimmed or S.structural or false
	local def = defOf(step.id)
	if def then syncMover(def, true) end
	if ui.box:IsShown() and ui.box.def and ui.box.def.id == step.id then EM.ShowBox(ui.box.def) end
	notify()
end

function EM.CanUndo() return S.open and #S.undo > 0 or false end

function EM.IsDirty() return S.open and S.dirty and true or false end

-- Moving ---------------------------------------------------------------------------------------------------------------------

-- Moves an element so its rect's top-left is (l, t); clamped on screen, stored against the nearest of the 9 anchors, in dp.
function EM.MoveTo(id, l, t)
	local def = defOf(id)
	if not def then return end

	local _, _, w, h = elementRect(def)
	local W, H = ns.Screen()
	l, t = EM.Clamp(l, t, w, h, W, H)
	local place = ns.Place(id)
	if def.link and ns.Link then
		local x, y = ns.Link.Offset(l, t, w, h, def.linkPoint)
		place.link, place.point, place.x, place.y = def.link, nil, round(x), round(y)
	else
		local point, x, y = EM.Anchor(l, t, l + w, t + h, W, H)
		place.point, place.x, place.y = point, round(ns.Unit(x)), round(ns.Unit(y))
	end
	ns.SetPlace(id, place)
	local m = S.movers[id]
	if m then layoutMover(m, l, t, w, h) end
end

local function cursor()
	local x, y = GetCursorPosition()
	local scale = UIParent:GetEffectiveScale()
	local _, H = ns.Screen()

	return x / scale, H - y / scale
end

local function onUpdate(m)
	local press = S.press
	if not press then return end

	if m.def.fixed then return end

	local cx, cy = cursor()
	local dx, dy = cx - press.cx, cy - press.cy
	if not press.moved then
		if dx * dx + dy * dy < SLOP * SLOP then return end

		press.moved = true
		push(m.def.id, "move")
		ui.box:Hide()
	end

	EM.MoveTo(m.def.id, press.l + dx, press.t + dy)
end

local function onDown(m, button)
	if button ~= "LeftButton" then return end

	local cx, cy = cursor()
	local l, t = elementRect(m.def)
	S.press = { cx = cx, cy = cy, l = l, t = t, moved = false }
	EM.Select(m.def.id)
	m:SetScript("OnUpdate", onUpdate)
end

local function onUp(m)
	m:SetScript("OnUpdate", nil)
	if not S.press then return end

	S.press = nil
	-- Linked boxes skipped their sync while the wheel was dragged.
	EM.RefreshAll()
	EM.ShowBox(m.def)
end

local function newMover(def)
	local m = CreateFrame("Frame", nil, UIParent)
	m.def = def
	m:SetFrameStrata("HIGH")
	m:EnableMouse(true)
	m.sel = make("Frame", m, "NineSliceCodeTemplate")
	m.sel:SetAllPoints()
	m.sel.SetKit = function(self, kit)
		if self.kit == kit then return end

		self.kit = kit
		if NineSliceUtil and NineSliceUtil.ApplyLayout then NineSliceUtil.ApplyLayout(self, SELECTION_LAYOUT, kit) end
	end
	m.hov = make("Frame", m, "NineSliceCodeTemplate")
	m.hov:SetAllPoints()
	m.hov:SetAlpha(0.4)
	m.hov:Hide()
	if NineSliceUtil and NineSliceUtil.ApplyLayout then NineSliceUtil.ApplyLayout(m.hov, SELECTION_LAYOUT, KIT_IDLE) end
	if m.hov.SetBlendMode then m.hov:SetBlendMode("ADD") end
	m.label = m:CreateFontString(nil, "OVERLAY", "GameFontHighlight")
	m.label:SetPoint("CENTER")
	m.label:SetMaxLines(2)
	m:SetScript("OnEnter", function(self) self.hov:Show() end)
	m:SetScript("OnLeave", function(self) self.hov:Hide() end)
	m:SetScript("OnMouseDown", onDown)
	m:SetScript("OnMouseUp", onUp)

	return m
end

function EM.RefreshAll()
	if not S.open then return end

	for _, def in ipairs(ns.Elements()) do
		local m = S.movers[def.id]
		if shownInEdit(def) then
			if not m then
				m = newMover(def)
				S.movers[def.id] = m
			end
			m.def = def
			m:Show()
			syncMover(def)
		elseif m then
			m:Hide()
		end
	end
	for id, m in pairs(S.movers) do
		if not defOf(id) then
			m:SetScript("OnUpdate", nil)
			m:Hide()
			S.movers[id] = nil
		end
	end
	restack()
	if S.selected and not defOf(S.selected) then EM.Deselect() end
end

-- Selection and settings box -------------------------------------------------------------------------------------------------

function EM.Select(id)
	S.selected = id
	restack()
	if id ~= (ui.box.def and ui.box.def.id) then ui.box:Hide() end
	notify()
end

function EM.Deselect()
	S.selected = nil
	ui.box:Hide()
	restack()
	notify()
end

function EM.Selected() return S.open and S.selected and defOf(S.selected) or nil end

local function snapPct(v) return math.floor(v / 5 + 0.5) * 5 end

-- Whole percents: 0.6 * 100 is 60.000000000000007 in floating point.
function EM.ScaleRange(def) return math.floor((def.minScale or 0.5) * 100 + 0.5), math.floor((def.maxScale or 2) * 100 + 0.5) end

-- A fixed spot on the left, mirrored on the right while the element sits under it. Both sides clear the camera cutout.
local function placeBox(def)
	local W = ns.Screen()
	local l, t, w, h = elementRect(def)
	local x, y = ns.Cutout() + ns.Dp(PANEL_X), ns.Dp(PANEL_Y)
	local right = t < y + ns.Dp(PANEL_H) and t + h > y and EM.SideFor(l, w, W, x + ns.Dp(PANEL_W)) == "right"
	local point = right and "TOPRIGHT" or "TOPLEFT"
	ui.box:ClearAllPoints()
	ui.box:SetPoint(point, UIParent, point, right and -x or x, -y)
end

function EM.ShowBox(def)
	if not S.open then return end

	local box = ui.box
	box.def = def
	local place = ns.Place(def.id)
	local minS, maxS = EM.ScaleRange(def)
	local setting = def.setting
	box.title:SetText(def.name or def.id)
	box.sliderLabel:SetText(setting and setting.label or "Scale")
	S.initing = true
	if box.slider and box.slider.Init then
		local formatters = {}
		if CreateMinimalSliderFormatter and MinimalSliderWithSteppersMixin then
			local right = MinimalSliderWithSteppersMixin.Label.Right
			formatters[right] = CreateMinimalSliderFormatter(right, function(v) return math.floor(v + 0.5) .. "%" end)
		end
		if setting then
			box.slider:Init(snapPct((tonumber(ns.Get(setting.key)) or 0) * 100), 0, 100, 20, formatters)
		else
			box.slider:Init(math.max(minS, math.min(maxS, snapPct((place.scale or 1) * 100))), minS, maxS, (maxS - minS) / 5, formatters)
		end
	end
	box.visible:SetChecked(place.visible ~= false)
	local option = def.option
	box.option:SetShown(option and true or false)
	box.optionText:SetShown(option and true or false)
	if option then
		box.optionText:SetText(option.label)
		box.option:SetChecked(ns.Get(option.key) and true or false)
	end
	S.initing = false
	box.reset:SetPoint("TOPLEFT", ns.Dp(PANEL_PAD), -ns.Dp(option and 118 or 104))
	box.remove:SetShown(not option)
	box.remove:SetEnabled(def.removable and true or false)
	box.note:SetText(def.fixed or REMOVE_NOTE)
	box.note:SetShown(def.fixed and true or not (def.removable or option))
	placeBox(def)
	box:Show()
end

-- Per-element edits, from the box or the hub page. pct is clamped to the element's range on the 5% grid.
function EM.SetScale(id, pct)
	local def = defOf(id)
	if S.initing or not (S.open and def) then return end
	-- def.setting = { key, label }: the slider is that setting in percent (0 = off), stored like the option checkbox.
	if def.setting then return ns.Set(def.setting.key, math.max(0, math.min(100, snapPct(pct))) / 100) end

	local minS, maxS = EM.ScaleRange(def)
	push(id, "scale")
	local place = ns.Place(id)
	place.scale = math.max(minS, math.min(maxS, snapPct(pct))) / 100
	ns.SetPlace(id, place)
	syncMover(def, true)
	notify()
end

function EM.SetVisible(id, on)
	local def = defOf(id)
	if S.initing or not (S.open and def) then return end

	push(id, "visible")
	local place = ns.Place(id)
	place.visible = on and true or false
	ns.SetPlace(id, place)
	syncMover(def)
	notify()
end

function EM.Reset(id)
	local def = defOf(id)
	if not (S.open and def) then return end

	push(id, "reset")
	setRaw(id, nil)
	-- def.resets: settings that belong to the element alone, back to their defaults with its place.
	for _, key in ipairs(def.resets or {}) do ns.Set(key, ns.DEFAULTS[key]) end
	syncMover(def, true)
	EM.ShowBox(def)
end

function EM.Remove(id)
	local index = S.open and id and id:match("^quick:(%d+)$")
	if not index or not ns.RemoveQuick then return end

	local i, n = tonumber(index), 0
	while defOf("quick:" .. (n + 1)) do n = n + 1 end
	if not ns.RemoveQuick(i) then return end

	-- The button count and the actions change at once and stay; the saved places renumber with them, so Cancel, Undo and
	-- Exit's revert put each remaining button back where it was, not where the removed one was.
	local snapshot = S.snapshot
	for j = i, n - 1 do snapshot["quick:" .. j] = snapshot["quick:" .. (j + 1)] end
	snapshot["quick:" .. n] = nil
	for k = #S.undo, 1, -1 do
		local j = tonumber(S.undo[k].id:match("^quick:(%d+)$"))
		if j == i then table.remove(S.undo, k) elseif j and j > i then S.undo[k].id = "quick:" .. (j - 1) end
	end
	S.structural, S.dirty = true, true
	EM.Deselect()
	EM.RefreshAll()
	notify()
end

-- An element's own setting (def.option = { key, label }), e.g. the stick's lock: the same ns.Set the hub uses, applied at once,
-- outside Undo / Cancel like any setting.
function EM.SetOption(id, on)
	local def = defOf(id)
	if S.initing or not (S.open and def and def.option) then return end

	ns.Set(def.option.key, on and true or false)
end

local function boxId() return ui.box.def and ui.box.def.id end
local function onOption(check) EM.SetOption(boxId(), check:GetChecked()) end
local function onScale(value) EM.SetScale(boxId(), value) end
local function onVisible(check) EM.SetVisible(boxId(), check:GetChecked()) end
local function onReset() EM.Reset(boxId()) end
local function onRemove() EM.Remove(boxId()) end

-- The element panel (M3), laid out in dp from its top-left.
local function buildBox()
	local box = CreateFrame("Frame", "ForeverywhereTouchEditBox", UIParent)
	box:SetSize(ns.Dp(PANEL_W), ns.Dp(PANEL_H))
	box:SetFrameStrata("DIALOG")
	box:SetFrameLevel(200)
	box:SetClampedToScreen(true)
	box:EnableMouse(true)
	box:Hide()
	local border = make("Frame", box, "DialogBorderTranslucentTemplate")
	border:SetAllPoints()
	box.title = box:CreateFontString(nil, "ARTWORK", "GameFontHighlight")
	box.title:SetPoint("TOP", 0, -ns.Dp(10))
	local close = make("Button", box, "UIPanelCloseButton")
	close:SetSize(ns.Dp(BTN_H), ns.Dp(BTN_H))
	close:SetPoint("TOPRIGHT", -ns.Dp(2), -ns.Dp(2))
	close:SetScript("OnClick", EM.Deselect)

	local x, w = ns.Dp(PANEL_PAD), ns.Dp(PANEL_W - 2 * PANEL_PAD)
	local label = box:CreateFontString(nil, "ARTWORK", "GameFontNormal")
	label:SetPoint("TOPLEFT", x, -ns.Dp(34))
	label:SetText("Scale")
	box.sliderLabel = label
	local slider = make("Frame", box, "MinimalSliderWithSteppersTemplate")
	slider:SetSize(w - SLIDER_VALUE_ROOM, ns.Dp(10))
	slider:SetPoint("TOPLEFT", x, -ns.Dp(50))
	if slider.RegisterCallback and MinimalSliderWithSteppersMixin then
		slider:RegisterCallback(MinimalSliderWithSteppersMixin.Event.OnValueChanged, function(_, value) onScale(value) end, box)
		local hit = ns.Dp(STEP_HIT)
		slider.Back:SetHitRectInsets(-(hit - 11), 0, -(hit - 19) / 2, -(hit - 19) / 2)
		slider.Forward:SetHitRectInsets(0, -(hit - 9), -(hit - 18) / 2, -(hit - 18) / 2)
	end
	box.slider = slider

	local check = make("CheckButton", box, "UICheckButtonTemplate")
	check:SetSize(ns.Dp(16), ns.Dp(16))
	check:SetPoint("TOPLEFT", x - ns.Dp(2), -ns.Dp(72))
	check:SetScript("OnClick", onVisible)
	local text = box:CreateFontString(nil, "ARTWORK", "GameFontHighlight")
	text:SetPoint("LEFT", check, "RIGHT", ns.Dp(2), 0)
	text:SetText("Visible")
	box.visible = check

	local option = make("CheckButton", box, "UICheckButtonTemplate")
	option:SetSize(ns.Dp(16), ns.Dp(16))
	option:SetPoint("TOPLEFT", x - ns.Dp(2), -ns.Dp(92))
	option:SetScript("OnClick", onOption)
	local optionText = box:CreateFontString(nil, "ARTWORK", "GameFontHighlight")
	optionText:SetPoint("LEFT", option, "RIGHT", ns.Dp(2), 0)
	box.option, box.optionText = option, optionText

	box.reset = redButton(box, "Reset position", w, ns.Dp(BTN_H), onReset)
	box.remove = redButton(box, "Remove", w, ns.Dp(BTN_H), onRemove)
	box.remove:SetPoint("TOPLEFT", x, -ns.Dp(132))
	box.note = box:CreateFontString(nil, "ARTWORK", "GameFontDisableSmall")
	box.note:SetPoint("TOPLEFT", x, -ns.Dp(158))
	box.note:SetWidth(w)
	box.note:SetJustifyH("LEFT")
	box.note:SetText(REMOVE_NOTE)

	return box
end

-- Grid, bar, root ------------------------------------------------------------------------------------------------------------

local function gridSpacing() return ns.Session() and GRID_TOUCH or GRID_DESKTOP end

local function pixel()
	local scale = UIParent:GetEffectiveScale()

	return scale > 0 and 1 / scale or 1
end

local function acquire(index)
	local line = S.lines[index]
	if not line then
		line = ui.grid:CreateLine(nil, "ARTWORK")
		S.lines[index] = line
	end

	return line
end

local function placeLine(line, color, vertical, offset, thick)
	line:SetColorTexture(color[1], color[2], color[3], color[4])
	line:SetThickness(thick * pixel())
	line:ClearAllPoints()
	line:SetStartPoint(vertical and "TOP" or "LEFT", ui.grid, vertical and offset or 0, vertical and 0 or offset)
	line:SetEndPoint(vertical and "BOTTOM" or "RIGHT", ui.grid, vertical and offset or 0, vertical and 0 or offset)
	line:Show()
end

function EM.LayoutGrid()
	if not ui then return end

	local W, H = ns.Screen()
	local step, used = gridSpacing(), 0
	local function add(color, vertical, offset, thick)
		used = used + 1
		placeLine(acquire(used), color, vertical, offset, thick)
	end

	add(LINE_CENTER, true, 0, 1.5)
	add(LINE_CENTER, false, 0, 1.5)
	for i = 1, math.floor(W / step / 2) do
		local color = i % 4 == 0 and LINE_MAJOR or LINE_MINOR
		add(color, true, i * step, 1)
		add(color, true, -i * step, 1)
	end
	for i = 1, math.floor(H / step / 2) do
		local color = i % 4 == 0 and LINE_MAJOR or LINE_MINOR
		add(color, false, i * step, 1)
		add(color, false, -i * step, 1)
	end
	for i = used + 1, #S.lines do S.lines[i]:Hide() end
end

local function onKey(bar, key)
	local handled = true
	local id = S.selected
	local step = (key == "LEFT" and { -1, 0 }) or (key == "RIGHT" and { 1, 0 }) or (key == "UP" and { 0, -1 }) or (key == "DOWN" and { 0, 1 })
	if key == "ESCAPE" then
		if S.selected then EM.Deselect() else EM.Exit() end
	elseif key == "Z" and IsControlKeyDown() then
		EM.Undo()
	elseif step and id then
		local def = defOf(id)
		local l, t = elementRect(def)
		push(id, "nudge")
		EM.MoveTo(id, l + step[1], t + step[2])
	else
		handled = false
	end
	bar:SetPropagateKeyboardInput(not handled)
end

local function build()
	if ui then return end

	ui = {}
	local root = CreateFrame("Frame", "ForeverywhereTouchEditRoot", UIParent)
	root:SetAllPoints()
	root:SetFrameStrata("BACKGROUND")
	root:EnableMouse(true)
	root:SetScript("OnMouseDown", function() EM.Deselect() end)
	root:Hide()
	local dim = root:CreateTexture(nil, "BACKGROUND")
	dim:SetAllPoints()
	dim:SetColorTexture(0, 0, 0, 0.25)
	ui.root = root
	ui.grid = CreateFrame("Frame", nil, root)
	ui.grid:SetAllPoints()
	ui.grid:SetFrameLevel(root:GetFrameLevel() + 1)

	-- M2: "Edit Mode · tap an element", then Undo · Cancel · Save · Exit from the right edge leftwards.
	local bar = CreateFrame("Frame", "ForeverywhereTouchEditBar", UIParent)
	bar:SetFrameStrata("HIGH")
	bar:SetFrameLevel(100)
	bar:SetPoint("TOP", UIParent, "TOP", 0, -ns.Dp(BAR_TOP))
	bar:SetSize(ns.Dp(BAR_W), ns.Dp(BAR_H))
	bar:EnableMouse(true)
	bar:Hide()
	local border = make("Frame", bar, "DialogBorderTranslucentTemplate")
	border:SetAllPoints()
	local label = bar:CreateFontString(nil, "ARTWORK", "GameFontNormal")
	label:SetPoint("LEFT", ns.Dp(2 * BAR_PAD), 0)
	label:SetText("Edit Mode · tap an element")
	local buttons = { { "exit", "Exit", function() EM.Exit() end }, { "save", SAVE or "Save", function() EM.Save() end },
		{ "cancel", CANCEL or "Cancel", function() EM.Cancel() end }, { "undo", "Undo", function() EM.Undo() end } }
	local w, h, gap, reach = ns.Dp(BTN_W), ns.Dp(BTN_H), ns.Dp(BTN_GAP), -ns.Dp((BAR_H - BTN_H) / 2)
	local prev
	for _, spec in ipairs(buttons) do
		local key, text, fn = spec[1], spec[2], spec[3]
		local b = redButton(bar, text, w, h, fn)
		-- The art is 20 dp; the hit area reaches the bar's edges.
		b:SetHitRectInsets(0, 0, reach, reach)
		if prev then b:SetPoint("RIGHT", prev, "LEFT", -gap, 0) else b:SetPoint("RIGHT", -ns.Dp(BAR_PAD), 0) end
		ui[key], prev = b, b
	end
	ui.bar = bar
	ui.box = buildBox()
	bar:SetScript("OnKeyDown", onKey)
end

-- Session --------------------------------------------------------------------------------------------------------------------

function EM.IsOpen() return S.open and true or false end

local function close()
	S.open, S.press, S.selected = false, nil, nil
	if ui then
		ui.root:Hide()
		ui.bar:Hide()
		ui.bar:EnableKeyboard(false)
		ui.box:Hide()
		ui.box.def = nil
	end
	for _, m in pairs(S.movers) do
		m:SetScript("OnUpdate", nil)
		m:Hide()
	end
	ns.SetEditing(false)
	ns.Fire("FWT_EDIT", false)
end

local function revert()
	local snapshot = S.snapshot or {}
	for id in pairs(ns.char.layout) do
		if not snapshot[id] then
			ns.Dirty(true)
			ns.char.layout[id] = nil
			ns.Fire("FWT_LAYOUT", id)
		end
	end
	for id, place in pairs(snapshot) do ns.SetPlace(id, place) end
end

local function begin()
	S.open, S.undo, S.dirty, S.trimmed, S.structural, S.press = true, {}, false, false, false, nil
	S.snapshot = snapshotLayout()
end

local function stop()
	revert()
	S.snapshot = nil
	close()
end

-- Edit Mode replaces the settings hub on screen. back runs on Exit in place of reopening the hub's Layout page.
function EM.Enter(back)
	if S.open or not ns.char then return end
	if InCombatLockdown() then return ns.Print(COMBAT_MSG) end

	S.back = back
	build()
	begin()
	S.selected = nil
	-- A draft without base is a whole-layout copy from before .49: it would put back places changed since, so it goes.
	local draft = ns.char.draft
	if type(draft) == "table" and type(draft.layout) == "table" and type(draft.base) == "table" then
		for id, place in pairs(draft.layout) do
			if samePlace(ns.char.layout[id] or false, draft.base[id]) then
				setRaw(id, place or nil)
				S.dirty, S.structural = true, true
			end
		end
	end
	dropDraft()
	if ns.Hub then ns.Hub.Close() end
	ui.root:Show()
	EM.LayoutGrid()
	ui.bar:Show()
	ui.bar:EnableKeyboard(true)
	ns.SetEditing(true)
	ns.Fire("FWT_EDIT", true)
	EM.RefreshAll()
	notify()
end

-- Unsaved work becomes the draft the next Enter resumes; the hub comes back on the Layout page, or Enter's back runs. True
-- when a draft was kept.
function EM.Exit()
	if not S.open then return false end

	local kept, back = S.dirty and draftOf() or nil, S.back
	if kept or ns.char.draft then ns.Dirty(true) end
	ns.char.draft = kept
	stop()
	if kept then ns.Print(DRAFT_MSG) end
	if back then back() elseif ns.Hub then ns.Hub.Open("layout") end

	return kept and true or false
end

local function writeIndex()
	if not ns.db then return end

	local realm, name = GetRealmName(), UnitName("player")
	if type(ns.db.layouts) ~= "table" then ns.db.layouts = {} end
	local _, class = UnitClass("player")
	ns.db.layouts[realm .. "-" .. name] = { name = name, realm = realm, class = class, level = UnitLevel("player"), layout = snapshotLayout() }
end

-- Elements with onSave (the Android keys) hand a changed place to their module, a linked one also when its anchor moved.
-- Returns their names.
local function handOff()
	local names, snapshot = {}, S.snapshot or {}
	local layout = ns.char.layout
	for _, def in ipairs(ns.Elements()) do
		local moved = not samePlace(snapshot[def.id], layout[def.id]) or def.link and not samePlace(snapshot[def.link], layout[def.link])
		if def.onSave and moved then
			def.onSave(ns.Place(def.id))
			names[#names + 1] = def.name or def.id
		end
	end

	return names
end

function EM.ReloadText(names)
	if #names == 1 then return ("Reload UI to apply the new %s position?"):format(names[1]) end

	return ("Reload UI to apply the new %s positions?"):format(table.concat(names, " and "))
end

function EM.Save()
	if not S.open then return end

	local moved = handOff()
	dropDraft()
	writeIndex()
	begin()
	notify()
	-- The app reads the keys from SavedVariables, which the client writes only on a reload or logout.
	if #moved > 0 then ns.Confirm(EM.ReloadText(moved), ReloadUI, RELOADUI or "Reload UI", CANCEL) end
end

function EM.Discard()
	if not S.open then return end

	revert()
	begin()
	EM.Deselect()
	EM.RefreshAll()
end

function EM.Cancel()
	if not S.open then return end
	if S.dirty then return ns.Confirm("Discard changes?", EM.Discard) end

	EM.Discard()
end

function EM.Toggle()
	if S.open then return EM.Exit() end

	EM.Enter()
end

-- Combat during a session: the work so far becomes the draft, the saved layout comes back (applied after combat).
ns.Listen("PLAYER_REGEN_DISABLED", function()
	if not S.open then return end

	-- An untouched session leaves no draft.
	if S.dirty then ns.char.draft = draftOf() end
	if ns.char.draft then ns.Dirty(true) end
	S.resume = true
	stop()
end)

ns.Listen("PLAYER_REGEN_ENABLED", function()
	if not S.resume then return end

	S.resume = false
	ns.Print("Resume editing: /ftui edit")
end)

ns.Listen("FWT_LAYOUT", function(id)
	if not S.open or S.press then return end

	-- Quick buttons come and go outside Edit Mode too (a spell dropped on the screen, the Buttons page).
	local def = defOf(id)
	if def and S.movers[id] then return syncMover(def) end

	EM.RefreshAll()
end)

ns.Listen("FWT_SCREEN", function()
	if not S.open then return end

	EM.LayoutGrid()
	EM.RefreshAll()
end)

-- The hub and /ftui change the same setting: keep an open panel's box in step.
ns.Listen("FWT_SETTING", function(key)
	local def = ui and ui.box:IsShown() and ui.box.def
	if def and def.option and def.option.key == key then EM.ShowBox(def) end
end)
ns.Listen("FWT_ENABLED", function(on) if not on and S.open then stop() end end)

-- One layout per character: the account index written on Save, for "Copy from character" and "Reset" in the options. ------------

function EM.Characters()
	local out = {}
	local layouts = ns.db and ns.db.layouts
	if type(layouts) ~= "table" then return out end

	local me = GetRealmName() .. "-" .. UnitName("player")
	for key, entry in pairs(layouts) do
		if key ~= me and type(entry.layout) == "table" and next(entry.layout) then out[#out + 1] = { key = key, name = entry.name, realm = entry.realm, class = entry.class, level = entry.level } end
	end
	table.sort(out, function(a, b) return a.key < b.key end)

	return out
end

-- The Android keys are account-wide (Buttons.lua): a character copy leaves them alone; Reset brings them home.
local function accountWide(id)
	local def = defOf(id)
	return def and def.onSave and true or false
end

local function replaceLayout(layout)
	local old = ns.char.layout
	for id in pairs(old) do
		if not layout[id] and not accountWide(id) then
			old[id] = nil
			ns.Fire("FWT_LAYOUT", id)
		end
	end
	for id, place in pairs(layout) do
		local def = defOf(id)
		local out = copy(place)
		if def and out.scale then out.scale = math.max(def.minScale or 0.5, math.min(def.maxScale or 2, out.scale)) end
		if not accountWide(id) then ns.SetPlace(id, out) end
	end
	dropDraft()
	writeIndex()
end

-- Reset also brings the account-wide keys home: their default place goes to the module (and so to the app) once.
function EM.ResetAll()
	if S.open or not ns.char then return end
	if InCombatLockdown() then return ns.Print(COMBAT_MSG) end

	replaceLayout({})
	for _, def in ipairs(ns.Elements()) do
		if def.onSave then
			setRaw(def.id, nil)
			def.onSave(ns.Place(def.id))
		end
	end
end

function EM.CopyFrom(key)
	if S.open or not ns.char then return end
	if InCombatLockdown() then return ns.Print(COMBAT_MSG) end

	local entry = ns.db and ns.db.layouts and ns.db.layouts[key]
	if entry and type(entry.layout) == "table" then replaceLayout(entry.layout) end
end

SLASH_FWTEDIT1 = "/ftedit"
SlashCmdList.FWTEDIT = function()
	if ns.Hub then return ns.Hub.Open("layout") end

	EM.Toggle()
end
