local ns = ForeverGoUI
if not (ns and ns.app) then return end

-- The ForeverGo settings hub: a full-height side sheet in the Game Settings chrome (Forever Controller Tweaks' window look),
-- docked per ns.Dock and laid out in dp. One side-tab column on the sheet's inner edge; pages register with AddPage and build
-- their rows with the widgets below. Own frames only: no UISpecialFrames, StaticPopup, Blizzard menus or SetCVar. Opens out of
-- combat only; combat closes it and offers to resume after.
--
--   ns.Hub.AddPage(id, { title, icon, order, hint, badge, hidden, build = function(page, ui) end })  registers or replaces a
--   page; badge() true shows a "new" dot on its tab (read on open and on Refresh). A hidden page has no tab and opens only by id.
--   ns.Hub.Open(id?)  the page id, else the last page, else the first. False in combat.
--   ns.Hub.Close(), ns.Hub.IsOpen(), ns.Hub.Refresh() (re-reads every row of the open page).
--   ns.Hub.Track(down, over, y)  one swipe poll of the body (the rail's pattern), y in UIParent units.
--
-- ui widgets (each returns its row; opts.desc a one-line description, opts.parent a key whose off greys the row,
-- opts.disabled() a reason string that greys it, opts.get / opts.set in place of ns.Get / ns.Set; a set returning false, why
-- leaves the value and shows why):
--   ui.Section(title)  ui.Toggle(key, label, opts)  ui.Stepper(key, label, { min, max, step, unit, fmt })
--   ui.Choice(key, label, ids, labels, opts)  ui.Button(label, fn, opts)  ui.Info(label, valueFn, opts)
-- A key the app owns (ns.OWNER) renders as Info, as does a row whose Set was refused.
--
--   ns.Confirm(text, onAccept, accept?, cancel?)  ForeverGo's own yes/no dialog, centred on screen.

local Hub = {}
ns.Hub = Hub

-- dp: board phone40 asked for the tabs 1.4x the Social window's (26 x 28 at a 31 pitch).
local TAB_W, TAB_H, TAB_PITCH, TAB_TOP, TAB_ICON, TAB_BADGE, TAB_REACH = 36, 40, 43, 21, 22, 14, 11
-- common-sidetab is 55 wide with its lip on the right; Blizzard centres the icon 3 left of the art (SidePanelTabButtonMixin),
-- which is 2 dp on a 36 dp tab.
local TAB_ICON_X = -2
-- dp: Blizzard's 24 close button (Mainline UIPanelCloseButtonDefaultAnchorsMixin), 15% under Camelot's 28; 44 dp target.
local CLOSE, CLOSE_REACH = 24, 10
-- PortraitFrameFlatBaseTemplate's Bg insets: the fill reaches under the portrait border's inner edge.
local BG_L, BG_T, BG_R, BG_B = 2, 20, 2, 3
-- Blizzard's Settings stepper arrows (MinimalSliderWithSteppersTemplate): 11 x 19 and 9 x 18 art drawn 4/3 in whole dp,
-- greyed at STEPPER_DISABLED_ALPHA.
local ARROW_LEFT, ARROW_RIGHT, ARROW_OFF, VALUE_W = { 15, 25 }, { 12, 24 }, 0.5, 64
-- The glyphs are white; #f8d14a on the open page, #c9a64a on the others.
local GOLD, GOLD_DIM = { 0.973, 0.82, 0.29 }, { 0.788, 0.651, 0.29 }
local ART = "Interface\\AddOns\\ForeverGo\\Art\\tab_"
local HUB_SCALE = 1.0
local BODY_W, TOP, INSET, PAD, ROW, GAP, BTN, CHECK, SECTION, LABEL_H = 465, 60, 8, 8, 44, 4, 40, 30, 40, 18
local ROW_W = BODY_W - 2 * (INSET + PAD)
local SLOP, BAR, MIN_THUMB, RESUME_SECONDS = 8, 4, 24, 10
local APP_NOTE = "Change in the ForeverGo app"
local DEFAULT_HINT = "Tap a row to change it. Changes apply now."

local PLACEHOLDERS = {
	{ "layout", "Layout" }, { "wheel", "Spellwheel" }, { "buttons", "Buttons" }, { "windows", "Windows/HUD" },
	{ "party", "Party" }, { "feel", "Feel" }, { "whatsnew", "What's new" }, { "app", "App link" },
}

local pages, hub, scroll, column, offer = {}, nil, nil, nil, nil
local current, resume, soon = nil, nil, false
local tabs = {}

local function sorted()
	local list = {}
	for _, page in pairs(pages) do if not page.spec.hidden then list[#list + 1] = page end end
	table.sort(list, function(a, b) return (a.spec.order or 0) < (b.spec.order or 0) end)

	return list
end

-- The Social window's side tab art (LargeSideTabButtonTemplate), stretched to the tab.
local function art(tab, layer, atlas)
	local tex = tab:CreateTexture(nil, layer)
	tex:SetAtlas(atlas)
	tex:SetAllPoints()

	return tex
end

local function tip(tab)
	GameTooltip:SetOwner(tab, "ANCHOR_RIGHT")
	GameTooltip:SetText(tab.page.spec.title)
end

local function font(parent, template, text)
	local fs = parent:CreateFontString(nil, "ARTWORK", template)
	fs:SetJustifyH("LEFT")
	fs:SetText(text or "")

	return fs
end

-- Rows -------------------------------------------------------------------------------------------------------------------

local function swiping() return hub and hub.moved end

local function blocked(opts)
	local reason = opts.disabled and opts.disabled()
	if reason then return reason end
	if opts.parent and not ns.Get(opts.parent) then return "" end
end

local function newRow(page, height, kind)
	local row = CreateFrame("Button", nil, page.content)
	row:SetSize(ROW_W, height)
	row:SetPoint("TOPLEFT", 0, -page.y)
	row.kind = kind
	page.y = page.y + height + GAP
	page.content:SetHeight(page.y)
	page.rows[#page.rows + 1] = row

	return row
end

local function labels(row, label, desc, right)
	row.label = font(row, "GameFontNormal", label)
	row.label:SetPoint("TOPLEFT", 8, desc and -6 or -(row:GetHeight() - LABEL_H) / 2)
	row.label:SetPoint("RIGHT", row, "RIGHT", -right, 0)
	row.label:SetHeight(LABEL_H)
	row.desc = font(row, "GameFontDisableSmall", desc)
	row.desc:SetPoint("TOPLEFT", row.label, "BOTTOMLEFT", 0, 0)
	row.desc:SetPoint("RIGHT", row, "RIGHT", -right, 0)
	row.descText = desc
end

-- desc line: the reason in red when blocked or refused, else the row's description.
local function paint(row, enabled, reason)
	row.label:SetFontObject(enabled and "GameFontNormal" or "GameFontDisable")
	row.desc:SetFontObject(reason and reason ~= "" and "GameFontRed" or "GameFontDisableSmall")
	row.desc:SetText(reason and reason ~= "" and reason or row.descText or "")
end

local function info(page, label, valueFn, opts)
	local row = newRow(page, ROW, "info")
	row:EnableMouse(false)
	labels(row, label, opts.desc, valueFn and 120 or 8)
	row.value = font(row, "GameFontHighlight")
	row.value:SetPoint("RIGHT", -8, 0)
	row.value:SetJustifyH("RIGHT")
	function row.refresh() row.value:SetText(valueFn and tostring(valueFn()) or "") end

	return row
end

local function onOff(v) return v and "On" or "Off" end

local function readOnly(page, key, label, show)
	return info(page, label, function() return show(ns.Get(key)) end, { desc = APP_NOTE })
end

local function binding(key, opts)
	local get = opts.get or function() return ns.Get(key) end
	local set = opts.set or function(v) return ns.Set(key, v) end

	return get, set
end

-- A refused set turns the row read-only for good: the key is the app's.
local function refuse(row, why)
	row.locked = true
	row.refused = why or APP_NOTE
	row.refresh()
end

local function toggle(page, key, label, opts)
	if ns.OWNER[key] == "app" then return readOnly(page, key, label, onOff) end

	local get, set = binding(key, opts)
	local row = newRow(page, ROW, "toggle")
	labels(row, label, opts.desc, CHECK + 16)
	local box = row:CreateTexture(nil, "BACKGROUND")
	box:SetAtlas("checkbox-minimal")
	box:SetSize(CHECK, CHECK)
	box:SetPoint("RIGHT", -8, 0)
	local check = row:CreateTexture(nil, "ARTWORK")
	check:SetAtlas("checkmark-minimal")
	check:SetAllPoints(box)
	row.check = check
	function row.refresh()
		local reason = row.refused or blocked(opts)
		row:SetEnabled(not row.locked and not reason)
		paint(row, not row.locked and not reason, reason)
		check:SetShown(not not get())
	end
	row:SetScript("OnClick", function()
		if swiping() then return end

		local ok, why = set(not get())
		if ok == false then return refuse(row, why) end

		row.refresh()
	end)

	return row
end

local function round(v, step) return math.floor(v / step + 0.5) * step end

-- Every dp value prints whole; other units keep the row's format.
function Hub.Format(v, unit, fmt, step)
	if unit == " dp" then return string.format("%.0f", v) .. unit end

	return string.format(fmt or (step < 1 and "%.2f" or "%.0f"), v) .. unit
end

-- One native stepper arrow: normal, pushed (dimmed) and disabled (greyed, Blizzard's alpha); a thumb-sized hit rect.
local function arrow(row, atlas, size)
	local b = CreateFrame("Button", nil, row)
	b:SetSize(BTN, BTN)
	for _, state in ipairs({ "Normal", "Pushed", "Disabled" }) do
		b["Set" .. state .. "Atlas"](b, atlas)
		local tex = b["Get" .. state .. "Texture"](b)
		if tex then
			tex:ClearAllPoints()
			tex:SetSize(size[1], size[2])
			tex:SetPoint("CENTER")
		end
	end
	local pushed, disabled = b:GetPushedTexture(), b:GetDisabledTexture()
	if pushed then pushed:SetVertexColor(0.75, 0.75, 0.75) end
	if disabled then
		disabled:SetDesaturated(true)
		disabled:SetAlpha(ARROW_OFF)
	end

	return b
end

local function stepper(page, key, label, opts)
	if ns.OWNER[key] == "app" then return readOnly(page, key, label, tostring) end

	local get, set = binding(key, opts)
	local min, max, step, unit = opts.min or 0, opts.max or 1, opts.step or 1, opts.unit or ""
	local row = newRow(page, ROW, "stepper")
	labels(row, label, opts.desc, 2 * BTN + VALUE_W)
	local minus = arrow(row, "Minimal_SliderBar_Button_Left", ARROW_LEFT)
	local plus = arrow(row, "Minimal_SliderBar_Button_Right", ARROW_RIGHT)
	plus:SetPoint("RIGHT", 0, 0)
	row.value = font(row, "GameFontHighlight")
	row.value:SetJustifyH("CENTER")
	row.value:SetSize(VALUE_W, LABEL_H)
	row.value:SetPoint("RIGHT", plus, "LEFT", 0, 0)
	minus:SetPoint("RIGHT", row.value, "LEFT", 0, 0)
	row.minus, row.plus = minus, plus
	row:EnableMouse(false)
	function row.refresh()
		local v = tonumber(get()) or min
		local reason = row.refused or row.why or blocked(opts)
		local live = not row.locked and not blocked(opts)
		minus:SetEnabled(live and v > min)
		plus:SetEnabled(live and v < max)
		paint(row, live, reason)
		row.value:SetText(Hub.Format(v, unit, opts.fmt, step))
	end
	local function nudge(dir)
		if swiping() then return end

		local v = tonumber(get()) or min
		local to = math.max(min, math.min(max, min + round(v + dir * step - min, step)))
		if to == v then return end

		local ok, why = set(to)
		if ok == false and not opts.set then return refuse(row, why) end

		row.why = ok == false and (why or "") or nil
		row.refresh()
	end
	minus:SetScript("OnClick", function() nudge(-1) end)
	plus:SetScript("OnClick", function() nudge(1) end)

	return row
end

local function choice(page, key, label, ids, names, opts)
	if ns.OWNER[key] == "app" then return readOnly(page, key, label, tostring) end

	local get, set = binding(key, opts)
	local top = label and LABEL_H + GAP or 0
	local row = newRow(page, top + BTN, "choice")
	row:EnableMouse(false)
	row.label = font(row, "GameFontNormal", label)
	row.label:SetPoint("TOPLEFT", 8, 0)
	row.desc = font(row, "GameFontDisableSmall")
	row.desc:SetPoint("TOPRIGHT", -8, 0)
	row.buttons = {}
	local w = (ROW_W - (#ids - 1) * GAP) / #ids
	for i, id in ipairs(ids) do
		local button = CreateFrame("Button", nil, row, "UIPanelButtonTemplate")
		button:SetSize(w, BTN)
		button:SetPoint("TOPLEFT", (i - 1) * (w + GAP), -top)
		button:SetText(names[i] or tostring(id))
		button:SetScript("OnClick", function()
			if swiping() or get() == id then return end

			local ok, why = set(id)
			if ok == false then return refuse(row, why) end

			row.refresh()
		end)
		row.buttons[i] = button
	end
	function row.refresh()
		local reason = row.refused or blocked(opts)
		local value = get()
		for i, button in ipairs(row.buttons) do
			button:SetEnabled(not row.locked and not reason)
			if ids[i] == value then button:LockHighlight() else button:UnlockHighlight() end
		end
		row.label:SetFontObject(reason and "GameFontDisable" or "GameFontNormal")
		row.desc:SetFontObject("GameFontRed")
		row.desc:SetText(reason or "")
	end

	return row
end

local function button(page, label, fn, opts)
	local row = newRow(page, BTN, "button")
	row:EnableMouse(false)
	local b = CreateFrame("Button", nil, row, "UIPanelButtonTemplate")
	b:SetAllPoints()
	b:SetText(label)
	b:SetScript("OnClick", function() if not swiping() then fn() end end)
	row.button = b
	function row.refresh() b:SetEnabled(not blocked(opts)) end

	return row
end

local function section(page, title)
	local row = newRow(page, SECTION, "section")
	row:EnableMouse(false)
	local bg = row:CreateTexture(nil, "BACKGROUND")
	bg:SetAtlas("UI-Character-Info-Title")
	bg:SetAllPoints()
	row.text = row:CreateFontString(nil, "ARTWORK", "GameFontHighlight")
	row.text:SetPoint("CENTER", 0, 1)
	row.text:SetText(title)
	function row.refresh() end

	return row
end

local function newUi(page)
	return {
		Section = function(title) return section(page, title) end,
		Toggle = function(key, label, opts) return toggle(page, key, label, opts or {}) end,
		Stepper = function(key, label, opts) return stepper(page, key, label, opts or {}) end,
		Choice = function(key, label, ids, names, opts) return choice(page, key, label, ids, names or ids, opts or {}) end,
		Button = function(label, fn, opts) return button(page, label, fn, opts or {}) end,
		Info = function(label, valueFn, opts) return info(page, label, valueFn, opts or {}) end,
	}
end

-- Body scroll ------------------------------------------------------------------------------------------------------------

local function maxScroll() return math.max(0, (current and current.content:GetHeight() or 0) - (scroll:GetHeight() or 0)) end

local function paintBar()
	local room, max = scroll:GetHeight() or 0, maxScroll()
	scroll.strip:SetShown(max > 0)
	if max <= 0 then return end

	local size = math.min(room, math.max(MIN_THUMB, room * room / (room + max)))
	local drop = -(scroll:GetVerticalScroll() or 0) / max * (room - size)
	scroll.thumb:SetHeight(size)
	scroll.thumb:ClearAllPoints()
	scroll.thumb:SetPoint("TOPLEFT", scroll.strip, "TOPLEFT", 0, drop)
	scroll.thumb:SetPoint("TOPRIGHT", scroll.strip, "TOPRIGHT", 0, drop)
end

local function scrollTo(y)
	scroll:SetVerticalScroll(math.max(0, math.min(y, maxScroll())))
	paintBar()
end

-- A tap leaves the rows alone; past SLOP dp the body follows the finger and rows ignore taps until one frame after it lifts
-- (the lift's click can arrive before this poll sees the button up).
function Hub.Track(down, over, y)
	if not hub then return end
	if not (down and (hub.drag or over)) then
		hub.moved = hub.moved == true and "lift" or false
		hub.drag = nil
		return
	end
	if not hub.drag then
		hub.drag = { y = y, from = scroll:GetVerticalScroll() or 0 }
		return
	end
	if not hub.moved and math.abs(y - hub.drag.y) < ns.Dp(SLOP) then return end

	hub.moved = true
	scrollTo(hub.drag.from + ns.Unit(y - hub.drag.y))
end

-- Frame ------------------------------------------------------------------------------------------------------------------

local function addPortrait()
	local nine = hub.NineSlice
	if NineSliceUtil and NineSliceUtil.ApplyLayoutByName then NineSliceUtil.ApplyLayoutByName(nine, "PortraitFrameTemplate") end
	local holder = CreateFrame("Frame", nil, hub)
	holder:SetSize(1, 1)
	holder:SetPoint("TOPLEFT")
	holder:SetFrameLevel(hub:GetFrameLevel() + 1)
	nine:SetFrameLevel(hub:GetFrameLevel() + 2)
	hub.ClosePanelButton:SetFrameLevel(nine:GetFrameLevel() + 1)
	hub.crest = ns.CrestPortrait(holder)
	local title = nine.Text
	title:ClearAllPoints()
	title:SetPoint("TOP", 0, -5)
	title:SetPoint("RIGHT", -24, 0)
	title:SetPoint("LEFT", 58, 0)
	hub.title = title
end

local function build()
	if hub then return end

	hub = CreateFrame("Frame", "ForeverGoHub", UIParent, "SettingsFrameTemplate")
	hub:SetFrameStrata("DIALOG")
	hub:SetFrameLevel(150)
	hub:EnableMouse(true)
	hub:Hide()
	-- The template's fill is translucent; the black underlay and the Bank frame's tiled body keep the sheet readable over the world.
	local bg = hub.Bg or hub
	if hub.Bg then
		bg:ClearAllPoints()
		bg:SetPoint("TOPLEFT", BG_L, -BG_T)
		bg:SetPoint("BOTTOMRIGHT", -BG_R, BG_B)
	end
	local underlay = bg:CreateTexture(nil, "BACKGROUND", nil, -8)
	underlay:SetColorTexture(0, 0, 0, 1)
	underlay:SetAllPoints()
	local body = bg:CreateTexture(nil, "BACKGROUND", nil, 1)
	body:SetAtlas("bank-frame-background")
	body:SetHorizTile(true)
	body:SetVertTile(true)
	body:SetAllPoints()
	body:SetAlpha(0.5)
	body:SetDesaturation(0.6)
	addPortrait()
	local close = hub.ClosePanelButton
	close:SetScript("OnClick", function() Hub.Close() end)
	close:SetSize(CLOSE, CLOSE)
	close:ClearAllPoints()
	close:SetPoint("TOPRIGHT", 1, 0)
	close:SetHitRectInsets(-CLOSE_REACH, -CLOSE_REACH, -CLOSE_REACH, -CLOSE_REACH)
	hub.hint = font(hub, "GameFontDisableSmall")
	hub.hint:SetPoint("TOPLEFT", 64, -33)
	hub.hint:SetPoint("RIGHT", -12, 0)

	local inset = CreateFrame("Frame", nil, hub, "InsetFrameTemplate")
	inset:SetPoint("TOPLEFT", INSET, -TOP)
	inset:SetPoint("BOTTOMRIGHT", -INSET, INSET)
	if inset.Bg then inset.Bg:SetAlpha(0.55) end

	scroll = CreateFrame("ScrollFrame", nil, inset)
	scroll:SetPoint("TOPLEFT", PAD, -PAD)
	scroll:SetPoint("BOTTOMRIGHT", -PAD, PAD)
	scroll:EnableMouse(true)
	scroll:EnableMouseWheel(true)
	scroll:SetScript("OnMouseWheel", function(_, delta) scrollTo((scroll:GetVerticalScroll() or 0) - delta * ROW) end)
	scroll:SetScript("OnUpdate", function()
		local _, y = GetCursorPosition()
		Hub.Track(IsMouseButtonDown and IsMouseButtonDown("LeftButton") and true or false, scroll:IsMouseOver(), y / UIParent:GetEffectiveScale())
	end)
	-- A thin gold thumb in the padding right of the rows, visual only (as the rail's).
	local strip = CreateFrame("Frame", nil, inset)
	strip:SetWidth(BAR)
	strip:SetPoint("TOPRIGHT", -2, -PAD)
	strip:SetPoint("BOTTOMRIGHT", -2, PAD)
	local track = strip:CreateTexture(nil, "ARTWORK")
	track:SetColorTexture(0, 0, 0, 0.4)
	track:SetAllPoints()
	scroll.thumb = strip:CreateTexture(nil, "OVERLAY")
	scroll.thumb:SetColorTexture(0.78, 0.6, 0.2, 0.5)
	scroll.strip = strip

	column = CreateFrame("Frame", nil, hub)
	hub:EnableKeyboard(true)
	hub:SetScript("OnKeyDown", function(self, key)
		if InCombatLockdown() then return end

		self:SetPropagateKeyboardInput(key ~= "ESCAPE")
		if key == "ESCAPE" then Hub.Close() end
	end)
end

-- Tabs hang off the sheet's right edge; a short sheet packs them closer. The tap area reaches into the gap below and outward.
local function layoutTabs()
	local list = sorted()
	local pitch = math.min(TAB_PITCH, math.floor(((hub:GetHeight() or 0) - TAB_TOP) / math.max(1, #list)))
	column:ClearAllPoints()
	column:SetSize(TAB_W, pitch * #list)
	column:SetPoint("TOPLEFT", hub, "TOPRIGHT", 0, -TAB_TOP)
	for i, page in ipairs(list) do
		local tab = tabs[i]
		if not tab then
			tab = CreateFrame("Button", nil, column)
			art(tab, "BACKGROUND", "common-sidetab")
			tab.selected = art(tab, "OVERLAY", "common-sidetab-selected")
			art(tab, "HIGHLIGHT", "common-sidetab-hover")
			tab.icon = tab:CreateTexture(nil, "ARTWORK")
			tab.icon:SetSize(TAB_ICON, TAB_ICON)
			tab.icon:SetPoint("CENTER", TAB_ICON_X, 0)
			tab.badge = tab:CreateTexture(nil, "OVERLAY", nil, 2)
			tab.badge:SetAtlas("communities-icon-notification")
			tab.badge:SetSize(TAB_BADGE, TAB_BADGE)
			tab.badge:SetPoint("CENTER", tab.icon, "TOPRIGHT", 0, 0)
			tab:SetScript("OnEnter", tip)
			tab:SetScript("OnLeave", function() GameTooltip:Hide() end)
			tabs[i] = tab
		end
		local open = page == current
		local tint = open and GOLD or GOLD_DIM
		tab.icon:SetTexture(page.spec.icon or ART .. page.id)
		tab.icon:SetVertexColor(tint[1], tint[2], tint[3])
		tab:SetSize(TAB_W, TAB_H)
		tab:SetHitRectInsets(0, -TAB_REACH, 0, TAB_H - pitch)
		tab:ClearAllPoints()
		tab:SetPoint("TOPLEFT", column, "TOPLEFT", 0, -(i - 1) * pitch)
		tab.selected:SetShown(open)
		tab:SetScript("OnClick", function() Hub.Open(page.id) end)
		tab.id, tab.page = page.id, page
		tab:Show()
	end
	for i = #list + 1, #tabs do tabs[i]:Hide() end
end

local function badges()
	for _, tab in ipairs(tabs) do
		local badge = tab.page and tab.page.spec.badge
		tab.badge:SetShown(not not (badge and badge()))
	end
end

local function place()
	local dock, scale = ns.Dock(), ns.Dp(HUB_SCALE)
	local top = ns.CrestTop(dock.top, scale)
	hub:SetScale(scale)
	hub:SetSize(BODY_W, (dock.bottom - top) / scale)
	hub:ClearAllPoints()
	hub:SetPoint("TOPLEFT", UIParent, "TOPLEFT", dock.left / scale, -top / scale)
	layoutTabs()
end

local function showPage(page)
	if current and current ~= page then current.content:Hide() end
	if not page.content then
		page.content = CreateFrame("Frame", nil, scroll)
		page.content:SetWidth(ROW_W)
		page.y, page.rows = 0, {}
		page.spec.build(page, newUi(page))
	end
	current = page
	ns.db.hub.page = page.id
	scroll:SetScrollChild(page.content)
	page.content:Show()
	hub.title:SetText("ForeverGo · " .. page.spec.title)
	hub.hint:SetText(page.spec.hint or DEFAULT_HINT)
	scrollTo(0)
	layoutTabs()
	Hub.Refresh()
end

-- Registry and entry points ----------------------------------------------------------------------------------------------

function Hub.AddPage(id, spec)
	local old = pages[id]
	if old and old.content then old.content:Hide() end
	pages[id] = { id = id, spec = spec }
	if old and old == current then current = nil end
	if hub and hub:IsShown() then
		if current then layoutTabs() else showPage(pages[id]) end
	end
end

function Hub.IsOpen() return not not (hub and hub:IsShown()) end

function Hub.Open(id)
	if InCombatLockdown() then
		ns.Print("Settings open out of combat")
		return false
	end
	if not ns.db then return false end

	if type(ns.db.hub) ~= "table" then ns.db.hub = {} end
	build()
	resume = nil
	if offer then offer:Hide() end
	local last = pages[ns.db.hub.page or ""]
	local page = pages[id or ""] or (last and not last.spec.hidden and last) or sorted()[1]
	hub:Show()
	place()
	showPage(page)

	return true
end

function Hub.Close()
	if hub then hub:Hide() end
end

function Hub.Refresh()
	if not (Hub.IsOpen() and current) then return end

	for _, row in ipairs(current.rows) do row.refresh() end
	badges()
	paintBar()
end

for i, p in ipairs(PLACEHOLDERS) do
	Hub.AddPage(p[1], { title = p[2], order = i * 10, build = function(_, ui) ui.Info("This page comes in a later ForeverGo update.") end })
end

-- Confirm --------------------------------------------------------------------------------------------------------------
-- Not a StaticPopup: those are Blizzard's frames, Windows.lua docks them under the top row, and showing one from addon code
-- taints it. Same look: the Dialog nine-slice with the dark dialog fill, in dp.

local DIALOG_W, DIALOG_PAD, DIALOG_BTN_W = 320, 16, 128
local dialog

local function buildDialog()
	dialog = CreateFrame("Frame", "ForeverGoConfirm", UIParent)
	dialog:SetFrameStrata("FULLSCREEN_DIALOG")
	dialog:SetToplevel(true)
	dialog:EnableMouse(true)
	dialog:Hide()
	CreateFrame("Frame", nil, dialog, "DialogBorderDarkTemplate"):SetAllPoints()
	dialog.text = dialog:CreateFontString(nil, "ARTWORK", "GameFontHighlight")
	dialog.text:SetWidth(DIALOG_W - 2 * DIALOG_PAD)
	dialog.text:SetPoint("TOP", 0, -DIALOG_PAD)
	dialog.yes = CreateFrame("Button", nil, dialog, "UIPanelButtonTemplate")
	dialog.no = CreateFrame("Button", nil, dialog, "UIPanelButtonTemplate")
	dialog.yes:SetSize(DIALOG_BTN_W, BTN)
	dialog.no:SetSize(DIALOG_BTN_W, BTN)
	dialog.yes:SetPoint("BOTTOMRIGHT", dialog, "BOTTOM", -GAP, DIALOG_PAD)
	dialog.no:SetPoint("BOTTOMLEFT", dialog, "BOTTOM", GAP, DIALOG_PAD)
	dialog.no:SetScript("OnClick", function() dialog:Hide() end)
	-- The secure reload cover must leave before combat: hiding a parent of a protected frame in combat is blocked.
	dialog:SetScript("OnHide", function() if ns.UncoverReload then ns.UncoverReload() end end)
	ns.Listen("PLAYER_REGEN_DISABLED", function() if dialog:IsShown() then dialog:Hide() end end)
	dialog:EnableKeyboard(true)
	dialog:SetScript("OnKeyDown", function(self, key)
		if InCombatLockdown() then return end

		self:SetPropagateKeyboardInput(key ~= "ESCAPE")
		if key == "ESCAPE" then self:Hide() end
	end)
end

function ns.Confirm(text, onAccept, accept, cancel)
	if not dialog then buildDialog() end

	dialog.text:SetText(text)
	dialog.yes:SetText(accept or YES)
	dialog.no:SetText(cancel or NO)
	dialog.yes:SetScript("OnClick", function()
		dialog:Hide()
		onAccept()
	end)
	dialog:SetScale(ns.Dp(1))
	dialog:SetSize(DIALOG_W, math.ceil(dialog.text:GetStringHeight() or 0) + 3 * DIALOG_PAD + BTN)
	dialog:ClearAllPoints()
	dialog:SetPoint("CENTER", UIParent, "CENTER")
	dialog:Show()
	-- ReloadUI itself is forbidden to addons here: the secure /reload button takes the tap instead.
	if onAccept == ReloadUI and ns.CoverReload then ns.CoverReload(dialog.yes) end
end

-- Combat -----------------------------------------------------------------------------------------------------------------

local function showOffer()
	if not offer then
		offer = CreateFrame("Button", nil, UIParent, "UIPanelButtonTemplate")
		offer:SetFrameStrata("DIALOG")
		offer:SetFrameLevel(150)
		offer:SetSize(240, BTN)
		offer:SetText("Resume ForeverGo settings")
		offer:SetScript("OnClick", function(self)
			self:Hide()
			Hub.Open(self.page)
		end)
	end
	local dock = ns.Dock()
	local serial = (offer.serial or 0) + 1
	offer.page, offer.serial, resume = resume, serial, nil
	offer:SetScale(ns.Dp(1))
	offer:ClearAllPoints()
	offer:SetPoint("TOP", UIParent, "TOP", 0, -ns.Unit(dock.top))
	offer:Show()
	if C_Timer and C_Timer.After then C_Timer.After(RESUME_SECONDS, function() if offer.serial == serial then offer:Hide() end end) end
end

ns.Listen("PLAYER_REGEN_DISABLED", function()
	-- An offer still up when the next fight starts is offered again after it.
	if offer and offer:IsShown() then
		resume = offer.page
		offer:Hide()
	end
	if not Hub.IsOpen() then return end

	resume = current and current.id
	Hub.Close()
end)

ns.Listen("PLAYER_REGEN_ENABLED", function()
	if not resume then return end

	ns.Print("Resume settings: /ftui")
	showOffer()
end)

ns.Listen("FWT_ENABLED", function(on) if not on then Hub.Close() end end)
ns.Listen("FWT_SCREEN", function() if Hub.IsOpen() then place() end end)

-- One redraw per frame however many settings change in it.
ns.Listen("FWT_SETTING", function()
	if soon or not Hub.IsOpen() then return end
	if not (C_Timer and C_Timer.After) then return Hub.Refresh() end

	soon = true
	C_Timer.After(0, function()
		soon = false
		Hub.Refresh()
	end)
end)
