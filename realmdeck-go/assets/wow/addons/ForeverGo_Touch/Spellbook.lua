local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- ForeverGo's touch spellbook (design C · Ledger): our own frame ForeverGoBook, a tall panel on the far left edge, drawn at the
-- hub's 0.8. Native square side tabs on the book's right edge switch pages: Spellbook (every spec's class spells under a
-- header per skill line; the default), General (Attack, racials), Professions, Items, Mounts & toys (only with the journals),
-- Macros, Go actions. An empty page hides its tab. Each page is a grid of 50-unit (40 dp) icons that scrolls on its own and
-- keeps its scroll while the book is open. Ranked spells show Max Rank first (a MAX pill; placed by name, see Actions.lua) and
-- then Rank N ... Rank 1 (a number pill; that spell ID). A tap opens the GameTooltip over the chat (Hud.lua ns.TipPlace); while
-- the Buttons page is picking, a tap picks instead.
-- A finger on the page: mostly vertical scrolls it (from an icon too) and coasts on release; mostly horizontal drags; a long
-- press shows the tooltip and the move after it drags.
-- Drag from the book: the engine's own drag (a cell's OnDragStart picks the entry up), so the release reaches the wheel
-- button's OnReceiveDrag (Slotless.lua reads the book entry, Book.DragEntry). Our ghost follows the finger, the slot under it
-- gets a hover ring (a quick button too), a page dot held 0.5 s turns the wheel. A release on open world makes a quick button,
-- on the Remove pill cancels; anywhere else the cursor is cleared.
-- Lift from the wheel (Wheel.lua FWT_LIFT) or a quick button: nothing goes on the cursor, the drag is ours (Book.LiftTick).
-- The book hides (our frame's Hide, no fade) and a small dark Remove pill with a red edge shows at the top centre (armed:
-- solid dark red, 1.08x), under the lifted action's ghost. On the pill the action is removed, on a wheel slot it moves or
-- swaps. A wheel action dropped on a quick button swaps with it, on open world becomes a new quick button there (the slot
-- empties), anywhere else stays; a quick button dropped anywhere else moves there. The book shows again on release.
-- While the book is open the wheel shows both rows (ns.Spellbook returns our frame, Wheel's syncGrid does the rest).
-- Combat: browse, search, jump and tooltips only; no drag, no Edit UI, a banner says why.
-- Taint: our own frames only. Nothing is hooked, reparented or written on SpellBookFrame or any Blizzard frame or table; the
-- GameTooltip is only owned and filled. No action slot is read or written: the wheel and quick buttons keep their own entries.
-- Blizzard's spellbook and its key stay Blizzard's.

local Actions = ns.Actions
local Book = {}
ns.Book = Book

local SCALE = 0.8
-- Book units (x SCALE = dp). Cells 70 wide (56 dp) and 84 tall (a name line under the icon), icons 50 (40 dp) in a 2-unit
-- edge; side tabs 40 (32 dp, 1.25x the native 32) on a 45 pitch.
local L = {
	w = 390, top = 60, tool = 44, inset = 8, pad = 8, cols = 5, cell = 70, row = 84, icon = 50, edge = 2, check = 26, header = 34,
	bar = 4,
	tab = 40, tabArt = 80, tabPitch = 45, tabMin = 40, tabTop = 36, btn = 40, field = 32, gap = 10, edit = 92, close = 32,
	pillH = 15, pillW = 19, pillPad = 4.5, pillEdge = 7,
}
-- dp: ghost size and its lift above the finger, the remove pill and its arm slop and growth, the tooltip's gap from the tabs.
local GHOST, LIFT, PILL_W, PILL_H, PILL_SLOP, TIP_GAP = 44, 40, 140, 40, 12, 8
-- dp between the pill's armed bottom and the ghost; seconds a click is swallowed after a drag ends (the release's own click).
local GHOST_GAP, SWALLOW = 4, 0.3
-- A quick button's alpha while it is being dragged.
local LIFT_DIM = 0.4
-- The remove pill armed: scale and the seconds to reach it.
local PILL_ARMED, PILL_TIME = 1.08, 0.1
local HOLD_TAB, DOT_HOVER, HOT_GROW, GHOST_ALPHA = 0.4, 0.5, 1.14, 0.9
-- dp a press must travel before its direction counts (the app has already held back its 10 dp slop); the coast's decay per
-- second and the speed (book units / s) under which it stops.
local AXIS_SLOP, FLING_DECAY, FLING_MIN = 4, 4, 30
local ICONS = [[Interface\Icons\]]
local QUESTION, CREST = ICONS .. "INV_Misc_QuestionMark", [[Interface\AddOns\ForeverGo\Crest]]
-- INV_Misc_QuestionMark's file id: the client's own "no icon".
local QUESTION_ID = 134400
local SECTION_ICONS = {
	spellbook = ICONS .. "INV_Misc_Book_09", professions = ICONS .. "INV_Pick_02", macros = ICONS .. "INV_Misc_Note_01",
	items = ICONS .. "INV_Misc_Bag_08", mounts = ICONS .. "Ability_Mount_RidingHorse", go = CREST,
}
local TAB_ART, TAB_PRESS, TAB_LIT = [[Interface\SpellBook\SpellBook-SkillLineTab]], [[Interface\Buttons\ButtonHilight-Square]], [[Interface\Buttons\CheckButtonHilight]]
-- The pill's X: the plain red cross, not the boxed exit button.
local HOT_ATLAS, EXIT_ATLAS = "gamepad-actionbar-circleslot-border-hover", "common-icon-redx"
local EXIT_FILE = [[Interface\Buttons\UI-GroupLoot-Pass-Up]]
local COMBAT_ICON = "UI-HUD-UnitFrame-Player-CombatIcon"
local CHECK = [[Interface\Buttons\UI-CheckBox-Check]]
-- The cell's plain edge: grey, gold (#FFD100, the native gold) once placed; the check in that gold over a dark shadow.
local EDGE_GREY, EDGE_GOLD, CHECK_SHADOW = { 0.35, 0.33, 0.3 }, { 1, 0.82, 0 }, 4
-- The design's rank pill (C_ledger.html .rp): #120c06 fill, a #8a6a34 edge (MAX: #3f8a2a, green #1eff00 text), white numbers.
local BADGE = {
	bgFile = [[Interface\Tooltips\UI-Tooltip-Background]], edgeFile = [[Interface\Tooltips\UI-Tooltip-Border]], edgeSize = 7,
	insets = { left = 2, right = 2, top = 2, bottom = 2 },
}
local BADGE_FILL, BADGE_EDGE = { 0.07, 0.05, 0.02 }, { 0.54, 0.42, 0.2 }
local MAX_EDGE, MAX_TEXT = { 0.25, 0.54, 0.16 }, { 0.12, 1, 0 }
-- The remove pill: the rank pill's badge in red. Armed: a solid dark red fill and a brighter edge.
local REMOVE_EDGE, REMOVE_HOT, REMOVE_FILL = { 0.7, 0.12, 0.08 }, { 1, 0.3, 0.22 }, { 0.42, 0.04, 0.02 }

-- Strings. The client reports one of these locales (enGB uses enUS, esMX esES); Blizzard's own globals cover the rest.
local STRINGS = {
	enUS = {
		edit = "Edit UI", combat = "In combat: browse only. Drag returns after combat.", max = "MAX",
		maxTip = "Max Rank: always your highest rank", rankTip = "Rank %d: stays at this rank", go = "Go actions",
		mounts = "Mounts & toys", choose = "Choose for %s", onWheel = "On the wheel: %s",
		quickFull = "No room for another quick button", quickFailed = "Couldn't place that there",
	},
	deDE = {
		edit = "UI bearbeiten", combat = "Im Kampf: nur ansehen. Ziehen geht nach dem Kampf wieder.", max = "MAX",
		maxTip = "Höchster Rang: immer dein höchster Rang", rankTip = "Rang %d: bleibt auf diesem Rang", go = "Go-Aktionen",
		mounts = "Reittiere & Spielzeug", choose = "Wählen für %s", onWheel = "Auf dem Rad: %s",
		quickFull = "Kein Platz für eine weitere Schnelltaste", quickFailed = "Konnte dort nicht platziert werden",
	},
	frFR = {
		edit = "Modifier l'IU", combat = "En combat : consultation seule. Le glisser revient après le combat.", max = "MAX",
		maxTip = "Rang max : toujours votre rang le plus élevé", rankTip = "Rang %d : reste à ce rang", go = "Actions Go",
		mounts = "Montures et jouets", choose = "Choisir pour %s", onWheel = "Sur la roue : %s",
		quickFull = "Plus de place pour un bouton rapide", quickFailed = "Impossible de le placer ici",
	},
	esES = {
		edit = "Editar IU", combat = "En combate: solo consulta. Podrás arrastrar tras el combate.", max = "MÁX",
		maxTip = "Rango máx.: siempre tu rango más alto", rankTip = "Rango %d: se queda en este rango", go = "Acciones Go",
		mounts = "Monturas y juguetes", choose = "Elegir para %s", onWheel = "En la rueda: %s",
		quickFull = "No caben más botones rápidos", quickFailed = "No se pudo colocar ahí",
	},
	itIT = {
		edit = "Modifica IU", combat = "In combattimento: solo consultazione. Il trascinamento torna dopo.", max = "MAX",
		maxTip = "Grado max: sempre il tuo grado più alto", rankTip = "Grado %d: resta a questo grado", go = "Azioni Go",
		mounts = "Cavalcature e giocattoli", choose = "Scegli per %s", onWheel = "Sulla ruota: %s",
		quickFull = "Nessuno spazio per un altro pulsante rapido", quickFailed = "Impossibile posizionarlo lì",
	},
	ptBR = {
		edit = "Editar IU", combat = "Em combate: só consulta. Arrastar volta após o combate.", max = "MÁX",
		maxTip = "Grau máx.: sempre o seu grau mais alto", rankTip = "Grau %d: fica neste grau", go = "Ações Go",
		mounts = "Montarias e brinquedos", choose = "Escolher para %s", onWheel = "Na roda: %s",
		quickFull = "Não há espaço para outro botão rápido", quickFailed = "Não foi possível colocar aí",
	},
	ruRU = {
		edit = "Изменить UI", combat = "В бою: только просмотр. Перетаскивание после боя.", max = "МАКС",
		maxTip = "Макс. ранг: всегда ваш высший ранг", rankTip = "Ранг %d: остается этим рангом", go = "Действия Go",
		mounts = "Транспорт и игрушки", choose = "Выбор для: %s", onWheel = "На колесе: %s",
		quickFull = "Больше нет места для быстрых кнопок", quickFailed = "Не удалось разместить здесь",
	},
	koKR = {
		edit = "UI 편집", combat = "전투 중: 보기만 가능. 전투 후 끌어 놓기 가능.", max = "최고",
		maxTip = "최고 레벨: 항상 가장 높은 레벨", rankTip = "%d 레벨: 이 레벨로 유지", go = "Go 동작",
		mounts = "탈것 및 장난감", choose = "%s에 사용할 항목 선택", onWheel = "휠 위치: %s",
		quickFull = "빠른 버튼을 더 추가할 수 없습니다", quickFailed = "그곳에 놓을 수 없습니다",
	},
	zhCN = {
		edit = "编辑界面", combat = "战斗中：仅可浏览。战斗结束后可拖动。", max = "最高",
		maxTip = "最高等级：始终使用你的最高等级", rankTip = "等级 %d：保持此等级", go = "Go 动作",
		mounts = "坐骑和玩具", choose = "为%s选择", onWheel = "轮盘位置：%s",
		quickFull = "无法再添加快捷按钮", quickFailed = "无法放置在那里",
	},
	zhTW = {
		edit = "編輯介面", combat = "戰鬥中：僅可瀏覽。戰鬥結束後可拖曳。", max = "最高",
		maxTip = "最高等級：一律使用你的最高等級", rankTip = "等級 %d：保持此等級", go = "Go 動作",
		mounts = "坐騎和玩具", choose = "為%s選擇", onWheel = "輪盤位置：%s",
		quickFull = "無法再新增快捷按鈕", quickFailed = "無法放置在那裡",
	},
}
local ALIASES = { enGB = "enUS", esMX = "esES" }

function Book.Strings(locale)
	local code = locale or (GetLocale and GetLocale()) or "enUS"
	return STRINGS[ALIASES[code] or code] or STRINGS.enUS
end

local T = Book.Strings()
Book.STRINGS, Book.L = STRINGS, L

-- Pages ----------------------------------------------------------------------------------------------------------------------

-- The side tabs' pages, in order: { id, name, icon, count, sections = { { name, entries } } }, ranks expanded (Actions.Expand)
-- and filtered by query; an empty page is left out, so its tab hides. Only the Spellbook page has headers (name), one per
-- class skill line (spec) in spellbook order; the rest are one plain grid.
function Book.Pages(all, query)
	local out = {}
	local function expand(entries)
		local list = {}
		for _, entry in ipairs(entries or {}) do
			for _, item in ipairs(Actions.Expand(entry)) do list[#list + 1] = item end
		end
		if query and query ~= "" then return Actions.Search(list, query) end

		return list
	end
	local function add(id, name, icon, sections)
		local n = 0
		for _, section in ipairs(sections) do n = n + #section.entries end
		if n > 0 then out[#out + 1] = { id = id, name = name, icon = icon or QUESTION, count = n, sections = sections } end
	end
	local function plain(id, name, icon, entries) add(id, name, icon, { { entries = expand(entries) } }) end
	local lines, order, general = {}, {}, {}
	for _, entry in ipairs(all.class or {}) do
		local line = entry.section or ""
		if entry.general then
			general[#general + 1] = entry
		elseif lines[line] then
			table.insert(lines[line], entry)
		else
			lines[line], order[#order + 1] = { entry }, line
		end
	end
	local specs = {}
	for _, line in ipairs(order) do
		local entries = expand(lines[line])
		if #entries > 0 then specs[#specs + 1] = { name = line, entries = entries } end
	end
	add("spellbook", _G.SPELLBOOK or "Spellbook", SECTION_ICONS.spellbook, specs)
	for _, entry in ipairs(all.racial or {}) do general[#general + 1] = entry end
	local first = general[1]
	plain("general", first and first.section or _G.GENERAL or "General", first and first.icon, general)
	plain("professions", _G.TRADE_SKILLS or "Professions", SECTION_ICONS.professions, all.professions)
	plain("items", _G.ITEMS or "Items", SECTION_ICONS.items, all.items)
	if all.mounts then plain("mounts", T.mounts, SECTION_ICONS.mounts, all.mounts) end
	plain("macros", _G.MACROS or "Macros", SECTION_ICONS.macros, all.macros)
	plain("go", T.go, SECTION_ICONS.go, all.go)

	return out
end

-- Each section's top (book units from the top of the grid) and the grid's height: a header when the section is named, then
-- rows of cols cells.
function Book.Offsets(sections, cols)
	local y, out = 0, {}
	for i, section in ipairs(sections) do
		out[i] = y
		y = y + (section.name and L.header or 0) + math.ceil(#section.entries / cols) * L.row
	end

	return out, y
end

-- Side tabs: the native pitch while they fit the book's height, else tighter, never under tabMin.
function Book.TabPitch(n, height) return math.max(L.tabMin, math.min(L.tabPitch, (height - L.tabTop) / math.max(1, n))) end

-- The remove pill: centred at the top of the screen under the safe inset, in UIParent units from the top-left, at scale k.
function Book.PillRect(k)
	local g, s = ns.Grid(), k or 1
	local w, h = ns.Dp(PILL_W * s), ns.Dp(PILL_H * s)
	local cy = g.T + ns.Dp(PILL_H) / 2

	return g.w / 2 - w / 2, cy - h / 2, w, h
end

-- Frames ---------------------------------------------------------------------------------------------------------------------

local book, scroll, grid, tool, banner, pill, ghost, hot, spot
local cells, headers, tabs = {}, {}, {}
local all, pages, sections, offsets, total = {}, {}, {}, {}, 0
-- The open page's id and each page's scroll while the book is open (reset by Open and by a new search).
local current, memory = "spellbook", {}
local query, press, drag, lifted, tipOwner, swallowUntil = "", nil, nil, nil, nil, 0
-- hover: where the cursor last was with the button up (the finger's landing point); fling: the coast's speed (book units / s);
-- heldCell: the cell a long press is on (the app's right click), so the move after it drags whatever its direction.
local hover, fling, heldCell

local function atlas(tex, name, fallback)
	if ns.Slot and ns.Slot.Atlas(name) then return tex:SetAtlas(name) end
	if fallback then tex:SetTexture(fallback) else tex:Hide() end
end

local function cursorUnits()
	local x, y = GetCursorPosition()
	local scale = UIParent:GetEffectiveScale()
	local _, h = ns.Screen()

	return x / scale, h - y / scale
end

local function room() return scroll and scroll:GetHeight() or 0 end

local function scrollTo(y)
	if not scroll then return end

	local v = math.max(0, math.min(y, total - room()))
	scroll:SetVerticalScroll(v)
	memory[current] = v
end

-- Shows that page (its tab lit) at the scroll it was left at.
function Book.Select(id)
	current = id
	Book.Paint()
end

function Book.Page() return current end

local function hideTip()
	if tipOwner and GameTooltip:IsOwned(tipOwner) then GameTooltip:Hide() end
	tipOwner = nil
end

-- Over the chat like every tooltip of ours (Hud.lua ns.TipPlace); without the HUD, right of the side tabs at the book's top.
local function tipAnchor(owner)
	GameTooltip:SetOwner(owner, "ANCHOR_NONE")
	tipOwner = owner
	if ns.TipPlace then return ns.TipPlace(GameTooltip) end

	local k = book:GetEffectiveScale() / UIParent:GetEffectiveScale()
	local x = ((book:GetRight() or 0) + L.tab) * k + ns.Dp(TIP_GAP)
	local _, h = ns.Screen()
	GameTooltip:ClearAllPoints()
	GameTooltip:SetPoint("TOPLEFT", UIParent, "TOPLEFT", x, -(h - (book:GetTop() or 0) * k))
end

local function describe(cell)
	local entry = cell.entry
	if not entry then return end

	tipAnchor(cell)
	local ok = entry.spell and not entry.item and pcall(GameTooltip.SetSpellByID, GameTooltip, entry.spell)
	ok = ok or entry.item and pcall(GameTooltip.SetItemByID, GameTooltip, entry.item)
	if not ok then
		GameTooltip:SetText(entry.name or "")
		if entry.section then GameTooltip:AddLine(entry.section, 1, 1, 1) end
	end
	if entry.max then GameTooltip:AddLine(T.maxTip, 0.25, 1, 0.25) end
	if entry.rank and not entry.max then GameTooltip:AddLine(T.rankTip:format(entry.rank), 1, 0.82, 0) end
	if cell.spot then GameTooltip:AddLine(T.onWheel:format(cell.spot), 0.7, 0.7, 0.7) end
	GameTooltip:Show()
end

-- Cells and headers -----------------------------------------------------------------------------------------------------------

local function wheelButtons() return ns.Wheel and ns.Wheel.buttons or {} end

local function markWheel(on)
	for _, button in ipairs(wheelButtons()) do ns.Slot.Selected(button, on) end
end

-- Above the finger, kept inside the safe area and below the remove pill while it shows: over the pill it sits under it, so the
-- X and "Remove" stay readable.
local function placeGhost()
	local x, y = cursorUnits()
	local g, half = ns.Grid(), ns.Dp(GHOST) / 2
	local top = g.T + half
	if pill and pill:IsShown() then
		local _, t, _, h = Book.PillRect(PILL_ARMED)
		top = t + h + ns.Dp(GHOST_GAP) + half
	end
	x = math.min(math.max(x, g.L + half), g.w - g.R - half)
	ghost:ClearAllPoints()
	ghost:SetPoint("CENTER", UIParent, "TOPLEFT", x, -math.max(y - ns.Dp(LIFT), top))
end

local function known(tex) return tex and tex ~= QUESTION and tex ~= QUESTION_ID and tex or nil end

-- What a drag carries, read from the entry before any Pickup* (never from the cursor): its spell, item or macro icon, else the
-- icon the entry was listed with, else the book's own. Never the question mark.
local function iconOf(entry)
	local spell, item, macro = entry.spell, entry.item, entry.macro
	local tex = item and C_Item and C_Item.GetItemIconByID and C_Item.GetItemIconByID(item)
		or not item and spell and C_Spell.GetSpellTexture(spell)
		or macro and select(2, GetMacroInfo(macro))
	return known(tex) or known(entry.icon) or SECTION_ICONS.spellbook
end

function Book.IconOf(entry) return iconOf(entry) end

-- Round like the wheel's buttons (Slot.Skin: the circle mask and ring), a little larger, at 90%.
-- empty: an empty quick button's lift, the black disc in the ring and no icon.
local function showGhost(icon, empty)
	ghost.icon:SetTexture(not empty and (known(icon) or SECTION_ICONS.spellbook) or nil)
	ns.Slot.Empty(ghost, empty)
	ghost:SetSize(ns.Dp(GHOST), ns.Dp(GHOST))
	ns.Slot.Size(ghost, ns.Dp(GHOST))
	ghost.fade:Stop()
	ghost:SetAlpha(GHOST_ALPHA)
	placeGhost()
	ghost:Show()
end

local function fail(text) UIErrorsFrame:AddMessage(text, 1, 0.1, 0.1) end

local function quickSize() return ns.Dp(ns.Buttons.QuickGrid().slot) end

-- Open world under the finger: no frame takes the mouse there (WorldFrame or nothing), and it is not the book.
local function overWorld()
	if book and book:IsShown() and book:IsMouseOver() then return false end

	local focus = GetMouseFoci and (GetMouseFoci() or {})[1] or GetMouseFocus and GetMouseFocus()
	return focus == nil or focus == WorldFrame
end

-- Quick button i centred on (x, y): EditMode.MoveTo clamps it on screen and saves it, the same path as Edit Mode's own moves.
local function moveQuick(i, x, y)
	local id = "quick:" .. i
	local l, t, r, b = ns.Rect(id)
	local w, h = l and r and r > l and r - l or quickSize(), t and b and b > t and b - t or quickSize()
	ns.EditMode.MoveTo(id, x - w / 2, y - h / 2)
end

-- Released on open world: a new quick button there with the dragged entry, read from the entry (Slotless.FromBook), never from
-- the cursor or a slot. Full, or nothing a button can hold: a native error and no button.
local function dropQuick(was)
	if InCombatLockdown() or not (ns.AddQuick and ns.Buttons and ns.EditMode) or ns.EditMode.IsOpen() then return end

	local entry = ns.Slotless.FromBook(was.entry)
	if not entry then return fail(T.quickFailed) end

	local i = ns.AddQuick(entry)
	if not i then return fail(T.quickFull) end

	moveQuick(i, was.x, was.y)
end

-- Picks the entry up for the engine's drag. False in combat, while picking, or when nothing reached the cursor.
function Book.StartDrag(entry)
	if drag or not entry or Actions.Picking() then return false end
	if InCombatLockdown() then
		banner:Show()
		return false
	end

	hideTip()
	local icon = iconOf(entry)
	pcall(entry.pick)
	if not GetCursorInfo() then return false end

	local kind, id = GetCursorInfo()
	drag = { entry = entry, kind = kind, id = id, up = 0, dot = 0 }
	drag.x, drag.y = cursorUnits()
	-- The book gets out of the way: the wheel, the space it covered and the world take the drop. It comes back on the same
	-- page and scroll (Book.Paint reads current and memory).
	book:Hide()
	showGhost(icon)
	-- The Remove pill shows here too: a release on it cancels the drag (nothing made, nothing changed).
	Book.ShowPill(true)
	if ns.Buttons then spot:SetSize(quickSize(), quickSize()) end
	markWheel(true)

	return true
end

-- landed: the engine took it (the cursor is empty, or holds what a filled slot handed back). The ghost snaps onto the slot
-- under the finger and fades; otherwise it just goes. Still held over open world: a new quick button there. Whatever is
-- still held then is cleared.
local function endDrag(landed)
	if not drag then return end

	local was = drag
	drag = nil
	spot:Hide()
	Book.ShowPill(false)
	if was.world and was.up > 0 and not was.armed then dropQuick(was) end
	if landed and hot:IsShown() and not was.armed then
		ghost:ClearAllPoints()
		ghost:SetPoint("CENTER", hot, "CENTER", 0, 0)
		ghost.fade:Play()
	else
		ghost:Hide()
	end
	hot:Hide()
	markWheel(false)
	if GetCursorInfo() then ClearCursor() end
	hideTip()
	swallowUntil = GetTime() + SWALLOW
	book:Show()
	-- The wheel's both-rows state follows the book (Wheel.lua syncGrid): the cursor cleared while the book was still hidden.
	ns.Fire("FWT_SPELLBOOK")
end

function Book.Dragging() return drag ~= nil end

-- The book entry being dragged (a Max entry stays Max on a slot-free button: the cursor alone can't say so).
function Book.DragEntry() return drag and drag.entry end

-- A cell owns its press from the button down (the app sends it at the touch-down point, the move right after, often before
-- any OnUpdate ran), so the direction never depends on the frame order. Ended by the cell's own up, not IsMouseButtonDown.
local function cellDown(cell)
	local x, y = cursorUnits()
	fling = nil
	press = { x = x, y = y, from = scroll:GetVerticalScroll() or 0, last = y, v = 0, held = heldCell == cell, cell = cell }
end

local function cellUp(cell)
	if not (press and press.cell == cell) then return end

	if press.scrolling then
		swallowUntil = GetTime() + SWALLOW
		if math.abs(press.v) >= FLING_MIN then fling = press.v end
	end
	press = nil
end

-- The engine's drag from a cell: mostly vertical since the down scrolls (trackScroll follows the finger until the cell's up),
-- unless a long press came first; otherwise the drag.
local function onDragStart(cell)
	if press and press.scrolling then return end

	local x, y = cursorUnits()
	if press and not press.held and press.axis ~= "x" and math.abs(y - press.y) >= math.abs(x - press.x) then
		press.scrolling, press.axis = true, "y"
		return hideTip()
	end
	press, heldCell = nil, nil
	Book.StartDrag(cell.entry)
end

local function makeCell()
	local cell = CreateFrame("Button", nil, grid)
	cell:SetSize(L.cell, L.row)
	cell:RegisterForClicks("LeftButtonUp")
	cell:RegisterForDrag("LeftButton")
	-- A plain square edge behind the icon, the icon centred inside it: nothing to misalign, nothing bleeds past it.
	cell.border = cell:CreateTexture(nil, "BORDER")
	cell.border:SetSize(L.icon + 2 * L.edge, L.icon + 2 * L.edge)
	-- The icon keeps its place in a square cell's top; the name goes under it.
	local rise = L.row / 2 - L.cell / 2
	cell.border:SetPoint("CENTER", 0, rise)
	cell.border:SetColorTexture(EDGE_GREY[1], EDGE_GREY[2], EDGE_GREY[3], 1)
	cell.icon = cell:CreateTexture(nil, "ARTWORK")
	cell.icon:SetSize(L.icon, L.icon)
	cell.icon:SetPoint("CENTER", 0, rise)
	cell.label = cell:CreateFontString(nil, "OVERLAY", "GameFontHighlightSmall")
	cell.label:SetPoint("TOP", cell.icon, "BOTTOM", 0, -(L.edge + 2))
	cell.label:SetWidth(L.cell - 4)
	cell.label:SetJustifyH("CENTER")
	cell.label:SetWordWrap(false)
	cell.icon:SetTexCoord(0.08, 0.92, 0.08, 0.92)
	local hover = cell:CreateTexture(nil, "HIGHLIGHT")
	hover:SetAllPoints(cell.icon)
	hover:SetTexture(TAB_PRESS)
	hover:SetBlendMode("ADD")
	-- Placed on the wheel or a quick button: a gold check in the icon's top-left corner (where, in the tooltip), over the same
	-- check in black a little larger, so it reads on bright icons.
	cell.check = cell:CreateTexture(nil, "OVERLAY", nil, 2)
	cell.check:SetSize(L.check, L.check)
	cell.check:SetPoint("TOPLEFT", cell.icon, "TOPLEFT", 1, -1)
	cell.check:SetTexture(CHECK)
	cell.check:SetVertexColor(EDGE_GOLD[1], EDGE_GOLD[2], EDGE_GOLD[3], 1)
	cell.checkShadow = cell:CreateTexture(nil, "OVERLAY", nil, 1)
	cell.checkShadow:SetSize(L.check + CHECK_SHADOW, L.check + CHECK_SHADOW)
	cell.checkShadow:SetPoint("CENTER", cell.check, "CENTER", 1, -1)
	cell.checkShadow:SetTexture(CHECK)
	cell.checkShadow:SetVertexColor(0, 0, 0, 0.9)
	cell.pill = CreateFrame("Frame", nil, cell, "BackdropTemplate")
	cell.pill:SetPoint("BOTTOMRIGHT", cell.icon, "BOTTOMRIGHT", -1, 1)
	cell.pill:SetHeight(L.pillH)
	if cell.pill.SetBackdrop then
		cell.pill:SetBackdrop(BADGE)
		cell.pill:SetBackdropColor(BADGE_FILL[1], BADGE_FILL[2], BADGE_FILL[3], 1)
	end
	cell.pill.text = cell.pill:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
	cell.pill.text:SetPoint("CENTER", 0, 0)
	cell:SetScript("OnDragStart", onDragStart)
	-- A long press (the app's right click at 450 ms, finger still): the tooltip, and the next move drags.
	cell:SetScript("OnMouseDown", function(self, mouse)
		if drag then return end
		if mouse == "LeftButton" then return cellDown(self) end
		if mouse ~= "RightButton" then return end

		heldCell = self
		if press and press.cell == self then press.held = true end
		describe(self)
	end)
	cell:SetScript("OnMouseUp", cellUp)
	cell:SetScript("OnDragStop", cellUp)
	cell:SetScript("OnLeave", function(self) if heldCell == self and not IsMouseButtonDown("LeftButton") then heldCell = nil end end)
	cell:SetScript("OnClick", function(self)
		if press and press.scrolling or drag or GetTime() < swallowUntil then return end

		local entry = self.entry
		if Actions.Use(entry) then return Book.Close() end

		describe(self)
	end)

	return cell
end

local function makeHeader()
	local header = CreateFrame("Frame", nil, grid)
	header:SetHeight(L.header)
	header.text = header:CreateFontString(nil, "ARTWORK", "GameFontNormal")
	header.text:SetPoint("LEFT", 4, 2)
	header.count = header:CreateFontString(nil, "ARTWORK", "GameFontDisableSmall")
	header.count:SetPoint("LEFT", header.text, "RIGHT", 6, 0)
	local line = header:CreateTexture(nil, "ARTWORK")
	line:SetPoint("BOTTOMLEFT", 0, 2)
	line:SetPoint("BOTTOMRIGHT", 0, 2)
	line:SetHeight(4)
	atlas(line, "spellbook-divider")
	if not line:IsShown() then
		line:Show()
		line:SetHeight(1)
		line:SetColorTexture(0.78, 0.6, 0.2, 0.5)
	end

	return header
end

-- Side tabs -------------------------------------------------------------------------------------------------------------------

local function makeTab(i)
	local tab = CreateFrame("CheckButton", nil, book)
	tab:SetSize(L.tab, L.tab)
	local art = tab:CreateTexture(nil, "BACKGROUND")
	art:SetTexture(TAB_ART)
	art:SetSize(L.tabArt, L.tabArt)
	art:SetPoint("TOPLEFT", -L.tab * 3 / 32, L.tab * 11 / 32)
	tab.icon = tab:CreateTexture(nil, "ARTWORK")
	tab.icon:SetAllPoints()
	tab:SetHighlightTexture(TAB_PRESS, "ADD")
	-- SetCheckedTexture takes no blend mode: CheckButtonHilight's black field drew opaque over the lit tab's icon.
	tab:SetCheckedTexture(TAB_LIT)
	tab:GetCheckedTexture():SetBlendMode("ADD")
	tab.count = tab:CreateFontString(nil, "OVERLAY", "NumberFontNormalSmall")
	tab.count:SetPoint("BOTTOMRIGHT", -1, 1)
	tab:SetScript("OnMouseDown", function(self) self.held = 0 end)
	tab:SetScript("OnUpdate", function(self, dt)
		if not self.held or not IsMouseButtonDown("LeftButton") then return end

		self.held = self.held + dt
		if self.held < HOLD_TAB or tipOwner == self then return end

		tipAnchor(self)
		GameTooltip:SetText(self.name or "")
		GameTooltip:Show()
	end)
	tab:SetScript("OnClick", function(self)
		local long = (self.held or 0) >= HOLD_TAB
		self.held = nil
		if long then return self:SetChecked(not self:GetChecked()) end

		hideTip()
		Book.Select(self.id)
	end)

	return tab
end

local function paintTabs()
	local pitch = Book.TabPitch(#pages, book:GetHeight())
	for i, page in ipairs(pages) do
		local tab = tabs[i] or makeTab(i)
		tabs[i] = tab
		tab.id, tab.name = page.id, page.name
		tab.icon:SetTexture(page.icon)
		tab.count:SetText(page.count)
		tab:SetChecked(page.id == current)
		tab:ClearAllPoints()
		tab:SetPoint("TOPLEFT", book, "TOPRIGHT", 0, -(L.tabTop + (i - 1) * pitch))
		tab:Show()
	end
	for i = #pages + 1, #tabs do tabs[i]:Hide() end
end

-- Paint -----------------------------------------------------------------------------------------------------------------------

-- MAX or the rank number on the design's dark pill, sized to its text, inside the icon's bottom-right corner.
local function paintPill(pill, entry)
	pill:SetShown(entry.rank ~= nil)
	if entry.rank == nil then return end

	local text, color, edge = pill.text, entry.max and MAX_TEXT or { 1, 1, 1 }, entry.max and MAX_EDGE or BADGE_EDGE
	text:SetText(entry.max and T.max or tostring(entry.rank))
	text:SetTextColor(color[1], color[2], color[3])
	if pill.SetBackdropBorderColor then pill:SetBackdropBorderColor(edge[1], edge[2], edge[3], 1) end
	pill:SetWidth(math.min(L.icon - 2, math.max(L.pillW, (text:GetStringWidth() or 0) + 2 * L.pillPad)))
end

-- The open tab's name, so the header says which page this is; while picking, what is being chosen for.
local function paintTitle()
	local picking, name = Actions.Picking(), _G.SPELLBOOK or "Spellbook"
	for _, page in ipairs(pages or {}) do
		if page.id == current then name = page.name end
	end
	book.title:SetText(picking and T.choose:format(picking) or name)
end

function Book.Paint()
	if not (book and book:IsShown()) then return end

	pages = Book.Pages(all, query)
	local page = pages[1]
	for _, p in ipairs(pages) do
		if p.id == current then page = p end
	end
	current = page and page.id or current
	paintTitle()
	sections = page and page.sections or {}
	offsets, total = Book.Offsets(sections, L.cols)
	grid:SetHeight(math.max(total, 1))
	local map, n = Actions.WheelMap(), 0
	local placed = Actions.Placed(map)
	for i, section in ipairs(sections) do
		local header = headers[i] or makeHeader()
		headers[i] = header
		header:ClearAllPoints()
		header:SetPoint("TOPLEFT", grid, "TOPLEFT", 0, -offsets[i])
		header:SetPoint("RIGHT", grid, "RIGHT", 0, 0)
		header.text:SetText(section.name)
		header.count:SetText(#section.entries)
		header:SetShown(section.name ~= nil)
		local top = offsets[i] + (section.name and L.header or 0)
		for k, entry in ipairs(section.entries) do
			n = n + 1
			local cell = cells[n] or makeCell()
			cells[n] = cell
			local key = Actions.EntryKey(entry)
			-- A single-rank spell shows only its Max entry; a slot placed elsewhere (Blizzard's book) holds its id.
			local single = entry.max and entry.ranks and #entry.ranks < 2 and "id:" .. tostring(entry.spell)
			local spot = map[key] or single and map[single]
			cell.entry, cell.spot = entry, spot
			cell:ClearAllPoints()
			cell:SetPoint("TOPLEFT", grid, "TOPLEFT", (k - 1) % L.cols * L.cell, -(top + math.floor((k - 1) / L.cols) * L.row))
			cell.icon:SetTexture(entry.icon or QUESTION)
			-- One line, cut with an ellipsis at the cell's width; ranks show the bare name, the pill tells them apart.
			cell.label:SetText(entry.name or "?")
			local isPlaced = not not (placed[key] or single and placed[single])
			local edge = isPlaced and EDGE_GOLD or EDGE_GREY
			cell.check:SetShown(isPlaced)
			cell.checkShadow:SetShown(isPlaced)
			cell.border:SetColorTexture(edge[1], edge[2], edge[3], 1)
			paintPill(cell.pill, entry)
			cell:Show()
		end
	end
	for i = #sections + 1, #headers do headers[i]:Hide() end
	for i = n + 1, #cells do cells[i]:Hide() end
	paintTabs()
	scrollTo(memory[current] or 0)
end

function Book.Reload()
	all = Actions.Load()
	Book.Paint()
end

local function paintCombat()
	local combat = InCombatLockdown()
	banner:SetShown(combat)
	tool.edit:SetEnabled(not combat)
end

-- Ticks -----------------------------------------------------------------------------------------------------------------------

-- The wheel button under the finger, if any.
-- The button under the finger: a wheel slot, or with quick a shown quick button (book drags, wheel lifts).
local function hotButton(quick)
	for _, button in ipairs(wheelButtons()) do
		if button:IsVisible() and button:IsMouseOver() then return button end
	end
	if not (quick and ns.Buttons) then return nil end

	for i = 1, ns.Buttons.MAX_QUICK or 0 do
		local button = _G["ForeverywhereTouchQuick" .. i]
		if button and button:IsVisible() and button:IsMouseOver() then return button, i end
	end
	-- Snap book spells in the gaps, without taking drops from other controls.
	if not drag or not overWorld() then return end
	local x, y = GetCursorPosition()
	local margin = ns.Dp(10) * UIParent:GetEffectiveScale()
	local nearest, best
	for _, button in ipairs(wheelButtons()) do
		if button:IsVisible() then
			local bx, by = button:GetCenter()
			local scale = button:GetEffectiveScale()
			local distance = (x - bx * scale)^2 + (y - by * scale)^2
			local radius = button:GetWidth() * scale / 2 + margin
			if distance <= radius^2 and (not best or distance < best) then
				nearest, best = button, distance
			end
		end
	end
	return nearest
end

local function trackDrag(dt)
	placeGhost()
	-- Where the finger was last down decides: after the release the pointer may be parked elsewhere (at once after a hold).
	if IsMouseButtonDown("LeftButton") then
		drag.x, drag.y = cursorUnits()
		drag.armed = Book.OverPill()
		drag.hot = not drag.armed and hotButton(true) or nil
		-- Over open world a faint quick-button outline marks where a release makes one.
		drag.world = not drag.hot and not drag.armed and ns.Buttons ~= nil and overWorld()
	end
	local button = drag.hot
	hot:SetShown(button ~= nil)
	spot:SetShown(drag.world)
	if drag.world then
		spot:ClearAllPoints()
		spot:SetPoint("CENTER", UIParent, "TOPLEFT", drag.x, -drag.y)
	end
	if button then
		local k = button:GetEffectiveScale() / UIParent:GetEffectiveScale()
		local bx, by = button:GetCenter()
		local d = button:GetWidth() * k * HOT_GROW
		hot:SetSize(d, d)
		hot:ClearAllPoints()
		hot:SetPoint("CENTER", UIParent, "BOTTOMLEFT", bx * k, by * k)
	end
	-- A page dot held under the finger turns the wheel (out of combat, the same write as the dot's own click).
	local over
	for p, dot in ipairs(ns.Wheel and ns.Wheel.dots or {}) do
		if dot:IsVisible() and dot:IsMouseOver() then over = p end
	end
	drag.dot = over and (over == drag.over and drag.dot or 0) + dt or 0
	drag.over = over
	if over and drag.dot >= DOT_HOVER and over ~= ns.Wheel.page and not InCombatLockdown() then ns.Wheel.header:SetAttribute("state-page", over) end
	drag.up = IsMouseButtonDown("LeftButton") and 0 or drag.up + 1
	-- Two ticks up: the engine's own drop onto an action button has run by then; what is still held was dropped elsewhere.
	-- Still held over a wheel button (no OnReceiveDrag or click reached it): it takes the entry now.
	local kind, id = GetCursorInfo()
	if drag.up >= 2 and kind and button and not drag.armed and button.fgOnSet and ns.Slotless.Receive(button) then kind, id = GetCursorInfo() end
	local landed = not kind or kind ~= drag.kind or id ~= drag.id
	if drag.up >= 2 or not kind then endDrag(landed) end
end

-- Released while scrolling: the page coasts on, slowing by FLING_DECAY per second, and stops at either end.
local function coast(dt)
	if not fling or dt <= 0 then return end

	local before = scroll:GetVerticalScroll() or 0
	scrollTo(before + fling * dt)
	fling = fling * math.exp(-FLING_DECAY * dt)
	if math.abs(fling) < FLING_MIN or (scroll:GetVerticalScroll() or 0) == before then fling = nil end
end

-- The whole page scrolls (the scroll frame under the cells, gaps and headers). The app (GestureReducer.kt) sends the button
-- down only once the finger has moved past its 10 dp slop, so the press starts where the finger landed: the cursor's last
-- place with the button up. Its direction is decided once: mostly vertical scrolls, 1:1 with the finger, from an icon too;
-- mostly horizontal is a drag (the wheel and the world are right of the book; onDragStart); after a long press, a drag.
local function trackScroll(dt)
	local x, y = cursorUnits()
	-- A cell's press ends at that cell's up (cellUp), or when the cell goes (a repaint, the book hidden).
	if press and press.cell and not press.cell:IsVisible() then press = nil end
	if not (IsMouseButtonDown("LeftButton") or press and press.cell) then
		if press and press.scrolling and math.abs(press.v) >= FLING_MIN then fling = press.v end
		press, hover = nil, { x = x, y = y }
		return coast(dt)
	end

	if not press then
		fling = nil
		local from = hover or { x = x, y = y }
		hover = nil
		if not scroll:IsMouseOver() then return end

		press = { x = from.x, y = from.y, from = scroll:GetVerticalScroll() or 0, last = from.y, v = 0, held = heldCell ~= nil }
	end

	local dx, dy = x - press.x, y - press.y
	if not press.axis and math.max(math.abs(dx), math.abs(dy)) > ns.Dp(AXIS_SLOP) then
		press.axis = (not press.held and math.abs(dy) >= math.abs(dx)) and "y" or "x"
	end
	if press.axis ~= "y" then return end

	press.scrolling = true
	hideTip()
	scrollTo(press.from - dy / ns.Dp(SCALE))
	-- Book units per second, smoothed over the last frames: what the coast starts from.
	if dt > 0 then press.v = 0.5 * press.v - 0.5 * (y - press.last) / ns.Dp(SCALE) / dt end
	press.last = y
end

function Book.Tick(dt)
	dt = dt or 0
	if drag then return trackDrag(dt) end
	if book and book:IsShown() then trackScroll(dt) end
end

-- The red remove pill ---------------------------------------------------------------------------------------------------------

function Book.OverPill()
	if not (pill and pill:IsShown()) then return false end

	local l, t, w, h = Book.PillRect(1)
	local slop = ns.Dp(PILL_SLOP)
	local x, y = cursorUnits()

	return x >= l - slop and x <= l + w + slop and y >= t - slop and y <= t + h + slop
end

-- At scale k about its centre: the anchor is in the pill's own (scaled) units.
local function placePill(k)
	local l, t, w, h = Book.PillRect(1)
	pill:SetScale(k)
	pill:ClearAllPoints()
	pill:SetPoint("CENTER", UIParent, "TOPLEFT", (l + w / 2) / k, -(t + h / 2) / k)
	pill.k = k
end

local function armPill(armed)
	local fill, edge = armed and REMOVE_FILL or BADGE_FILL, armed and REMOVE_HOT or REMOVE_EDGE
	pill:SetBackdropColor(fill[1], fill[2], fill[3], 1)
	pill:SetBackdropBorderColor(edge[1], edge[2], edge[3], 1)
	pill.armed = armed
end

-- Eases toward 1.08 while armed and back to 1, PILL_TIME for the whole way.
local function tickPill(dt)
	local armed = Book.OverPill()
	if armed ~= pill.armed then armPill(armed) end
	local goal, step = armed and PILL_ARMED or 1, (PILL_ARMED - 1) * dt / PILL_TIME
	local k = goal > pill.k and math.min(goal, pill.k + step) or math.max(goal, pill.k - step)
	if k ~= pill.k then placePill(k) end
end

-- Lifts -----------------------------------------------------------------------------------------------------------------------

-- The Remove pill, for a lift or a book drag: placed at rest and disarmed.
function Book.ShowPill(on)
	if not pill then return end
	if not on then return pill:Hide() end

	placePill(1)
	armPill(false)
	pill:Show()
end

-- The book, the Remove pill and the lifted icon's ghost.
local function liftShow(icon, empty)
	hideTip()
	book:Hide()
	showGhost(icon, empty)
	Book.ShowPill(true)
end

local function liftHide(reopen)
	Book.ShowPill(false)
	ghost:Hide()
	hideTip()
	swallowUntil = GetTime() + SWALLOW
	if reopen then book:Show() end
end

-- Build -----------------------------------------------------------------------------------------------------------------------

-- Edit UI wears the search box's own border (the template's Left / Middle / Right pieces), so the two read as one row.
local function borrowBorder(button, box)
	local made = {}
	for _, key in ipairs({ "Left", "Middle", "Right" }) do
		local from, tex = box[key], button:CreateTexture(nil, "BACKGROUND")
		local atlas = from and from.GetAtlas and from:GetAtlas()
		if atlas then
			tex:SetAtlas(atlas)
		elseif from then
			tex:SetTexture(from:GetTexture())
			tex:SetTexCoord(from:GetTexCoord())
		end
		tex:SetWidth(from and from:GetWidth() or 8)
		made[key] = tex
	end
	local left, mid, right = made.Left, made.Middle, made.Right
	left:SetPoint("TOPLEFT") left:SetPoint("BOTTOMLEFT")
	right:SetPoint("TOPRIGHT") right:SetPoint("BOTTOMRIGHT")
	mid:SetPoint("TOPLEFT", left, "TOPRIGHT") mid:SetPoint("BOTTOMRIGHT", right, "BOTTOMLEFT")
end

local function addPortrait()
	local nine = book.NineSlice
	if nine and NineSliceUtil and NineSliceUtil.ApplyLayoutByName then NineSliceUtil.ApplyLayoutByName(nine, "PortraitFrameTemplate") end
	book.crest = ns.CrestPortrait(book)
	book.title = nine and nine.Text or book:CreateFontString(nil, "OVERLAY", "GameFontNormal")
	book.title:ClearAllPoints()
	book.title:SetPoint("TOP", 0, -5)
	book.title:SetPoint("LEFT", 58, 0)
	book.title:SetPoint("RIGHT", -24, 0)
end

local function buildPill()
	pill = CreateFrame("Frame", "ForeverGoRemovePill", UIParent, "BackdropTemplate")
	pill:SetFrameStrata("FULLSCREEN_DIALOG")
	pill:EnableMouse(false)
	pill:Hide()
	pill:SetSize(ns.Dp(PILL_W), ns.Dp(PILL_H))
	local inset = ns.Dp(2)
	local insets = { left = inset, right = inset, top = inset, bottom = inset }
	pill:SetBackdrop({ bgFile = BADGE.bgFile, edgeFile = BADGE.edgeFile, edgeSize = ns.Dp(8), insets = insets })
	local icon = pill:CreateTexture(nil, "OVERLAY")
	pill.icon = icon
	icon:SetSize(ns.Dp(24), ns.Dp(24))
	icon:SetPoint("LEFT", ns.Dp(8), 0)
	atlas(icon, EXIT_ATLAS, EXIT_FILE)
	pill.text = pill:CreateFontString(nil, "OVERLAY", "GameFontNormal")
	pill.text:SetPoint("LEFT", icon, "RIGHT", ns.Dp(6), 0)
	pill.text:SetPoint("RIGHT", -ns.Dp(8), 0)
	pill.text:SetText(_G.REMOVE or "Remove")
	pill:SetScript("OnUpdate", function(_, dt)
		tickPill(dt or 0)
		placeGhost()
	end)
end

local function build()
	if book then return end

	book = CreateFrame("Frame", "ForeverGoBook", UIParent, "SettingsFrameTemplate")
	book:SetFrameStrata("DIALOG")
	book:SetFrameLevel(120)
	book:EnableMouse(true)
	book:Hide()
	-- Fully opaque: the template's fill is translucent and the player frame sits under the title band. Hub.lua's Bg insets.
	local underlay = book:CreateTexture(nil, "BACKGROUND", nil, -8)
	underlay:SetColorTexture(0, 0, 0, 1)
	underlay:SetPoint("TOPLEFT", 2, -20)
	underlay:SetPoint("BOTTOMRIGHT", -2, 3)
	addPortrait()
	local close = book.ClosePanelButton
	if close then
		close:SetScript("OnClick", function() Book.Close(true) end)
		close:SetSize(L.close, L.close)
		close:ClearAllPoints()
		close:SetPoint("TOPRIGHT", 1, 0)
	end

	tool = CreateFrame("Frame", nil, book)
	tool:SetPoint("TOPLEFT", L.inset, -L.top + 4)
	tool:SetPoint("TOPRIGHT", -L.inset, -L.top + 4)
	tool:SetHeight(L.btn)
	-- Search and Edit UI: one height, centred on the row (tops and bottoms line up), 8 dp apart; Edit UI keeps a 40-unit target.
	tool.edit = CreateFrame("Button", nil, tool)
	tool.edit:SetSize(L.edit, L.field)
	tool.edit:SetPoint("RIGHT", 0, 0)
	tool.edit:SetHitRectInsets(0, 0, (L.field - L.btn) / 2, (L.field - L.btn) / 2)
	tool.edit:SetNormalFontObject("GameFontNormal")
	tool.edit:SetHighlightFontObject("GameFontHighlight")
	tool.edit:SetDisabledFontObject("GameFontDisable")
	tool.edit:SetText(T.edit)
	tool.edit:SetHighlightTexture(TAB_PRESS, "ADD")
	tool.edit:SetScript("OnClick", function()
		if InCombatLockdown() then return end

		Book.Close()
		if ns.EditMode then ns.EditMode.Enter(Book.Open) end
	end)
	local search = CreateFrame("EditBox", nil, tool, "SearchBoxTemplate")
	search:SetHeight(L.field)
	search:SetPoint("LEFT", 8, 0)
	search:SetPoint("RIGHT", tool.edit, "LEFT", -L.gap, 0)
	borrowBorder(tool.edit, search)
	search:SetAutoFocus(false)
	-- Our own box: its script is ours to replace; the template's handler still runs (placeholder, clear button).
	search:SetScript("OnTextChanged", function(self)
		if SearchBoxTemplate_OnTextChanged then SearchBoxTemplate_OnTextChanged(self) end
		local text = self:GetText() or ""
		if text == query then return end

		query, memory = text, {}
		Book.Paint()
	end)
	tool.search = search

	local inset = CreateFrame("Frame", nil, book, "InsetFrameTemplate")
	inset:SetPoint("TOPLEFT", L.inset, -(L.top + L.tool))
	inset:SetPoint("BOTTOMRIGHT", -L.inset, L.inset)
	scroll = CreateFrame("ScrollFrame", nil, inset)
	scroll:SetPoint("TOPLEFT", L.pad, -L.pad)
	scroll:SetPoint("BOTTOMRIGHT", -L.pad, L.pad)
	scroll:EnableMouse(true)
	scroll:EnableMouseWheel(true)
	scroll:SetScript("OnMouseWheel", function(_, delta) scrollTo((scroll:GetVerticalScroll() or 0) - delta * L.row) end)
	grid = CreateFrame("Frame", nil, scroll)
	grid:SetWidth(L.cols * L.cell)
	scroll:SetScrollChild(grid)

	banner = CreateFrame("Frame", nil, inset)
	banner:SetPoint("BOTTOMLEFT", 2, 2)
	banner:SetPoint("BOTTOMRIGHT", -2, 2)
	banner:SetHeight(L.btn + 8)
	banner:SetFrameLevel(scroll:GetFrameLevel() + 20)
	local band = banner:CreateTexture(nil, "BACKGROUND")
	band:SetAllPoints()
	band:SetColorTexture(0, 0, 0, 0.85)
	local swords = banner:CreateTexture(nil, "ARTWORK")
	swords:SetSize(24, 24)
	swords:SetPoint("LEFT", 6, 0)
	atlas(swords, COMBAT_ICON)
	banner.text = banner:CreateFontString(nil, "ARTWORK", "GameFontRed")
	banner.text:SetPoint("LEFT", 36, 0)
	banner.text:SetPoint("RIGHT", -6, 0)
	banner.text:SetJustifyH("LEFT")
	banner.text:SetText(T.combat)
	banner:Hide()

	book:SetScript("OnShow", function()
		paintTitle()
		paintCombat()
		Book.Reload()
	end)
	book:SetScript("OnHide", function()
		press, hover, fling, heldCell = nil, nil, nil, nil
		hideTip()
	end)

	ghost = CreateFrame("Frame", "ForeverGoBookGhost", UIParent)
	ghost:SetFrameStrata("TOOLTIP")
	ghost:EnableMouse(false)
	ghost.icon = ghost:CreateTexture(nil, "ARTWORK")
	ns.Slot.Skin(ghost, ghost.icon)
	ns.Slot.Empty(ghost, false)
	ghost.fade = ghost:CreateAnimationGroup()
	local fade = ghost.fade:CreateAnimation("Alpha")
	fade:SetDuration(0.12)
	fade:SetFromAlpha(GHOST_ALPHA)
	fade:SetToAlpha(0)
	ghost.fade:SetScript("OnFinished", function() ghost:Hide() end)
	ghost:Hide()
	hot = CreateFrame("Frame", nil, UIParent)
	hot:SetFrameStrata("TOOLTIP")
	hot:EnableMouse(false)
	hot.ring = hot:CreateTexture(nil, "OVERLAY")
	hot.ring:SetAllPoints()
	hot.ring:SetBlendMode("ADD")
	atlas(hot.ring, HOT_ATLAS, [[Interface\Buttons\UI-ActionButton-Border]])
	hot:Hide()
	spot = CreateFrame("Frame", nil, UIParent)
	spot:SetFrameStrata("FULLSCREEN_DIALOG")
	spot:EnableMouse(false)
	spot.ring = spot:CreateTexture(nil, "OVERLAY")
	spot.ring:SetAllPoints()
	spot.ring:SetAlpha(0.4)
	atlas(spot.ring, HOT_ATLAS, [[Interface\Buttons\UI-ActionButton-Border]])
	spot:Hide()

	buildPill()
	CreateFrame("Frame"):SetScript("OnUpdate", function(_, dt) Book.Tick(dt) end)
end

-- Tall on the far left: from under the top safe inset (the crest on screen, ns.CrestTop) to the bottom one, at the hub's scale.
local function place()
	local g = ns.Grid()
	local k = ns.Dp(SCALE)
	local top = ns.CrestTop(g.T, k)
	book:SetScale(k)
	book:SetSize(L.w, (g.h - top - g.B) / k)
	book:ClearAllPoints()
	book:SetPoint("TOPLEFT", UIParent, "TOPLEFT", g.L / k, -top / k)
end

-- Quick buttons and wheel lifts ---------------------------------------------------------------------------------------------

-- A quick button dragged outside Edit Mode and out of combat, or a wheel action lifted (an outward drag, Wheel.lua): nothing
-- goes on the cursor. The quick wrapper on its OnDragStart only marks "lift" with its number, the wheel's fires FWT_LIFT
-- with its button's; the drag is ours, carrying the entry (Buttons.QuickEntry, Wheel.Entry). The release (Book.LiftTick): on
-- the Remove pill it goes; on a wheel slot of our own set it goes there and what the slot held comes back to where the lift
-- started (a swap; a quick button with nothing to take goes); anywhere else a quick button moves there, saved
-- (EditMode.MoveTo), and a wheel action stays. Empty quick buttons drag the same way, as the empty disc.
Book.QUICK_DRAG = [[
if owner:GetAttribute("editing") == 1 or PlayerInCombat() then return false end
owner:SetAttribute("lift", self:GetAttribute("fgquick"))
return false
]]

local quickHeader = _G.ForeverywhereTouchQuick
local lifter = CreateFrame("Frame")

local function removeLifted(lift)
	if lift.wheel then return ns.Wheel.SetEntry(lift.set, lift.i, nil) end

	ns.RemoveQuick(lift.i)
end

local function dropOnWheel(lift, button)
	local wheel = ns.Wheel
	local set, j = wheel.Ap(), button.fwtIndex
	if not (wheel.Own() and j) or lift.wheel and lift.set == set and lift.i == j then return end

	local held = wheel.Entry(set, j)
	wheel.SetEntry(set, j, lift.entry)
	if lift.wheel then return wheel.SetEntry(lift.set, lift.i, held) end
	if held then return ns.Buttons.SetQuick(lift.i, held) end

	ns.RemoveQuick(lift.i)
end

-- A wheel lift onto quick button j: they swap, so nothing is lost; the slot gets the quick button's entry, or empties.
local function wheelToQuick(lift, j)
	local held = ns.Buttons.QuickEntry(j)
	ns.Buttons.SetQuick(j, lift.entry)
	ns.Wheel.SetEntry(lift.set, lift.i, held)
end

-- A wheel lift on open world: a new quick button there takes it and the slot empties. Full: a native error, nothing moves.
local function wheelToWorld(lift)
	if not (ns.AddQuick and ns.Buttons and ns.EditMode) or ns.EditMode.IsOpen() then return end

	local i = ns.AddQuick(lift.entry)
	if not i then return fail(T.quickFull) end

	moveQuick(i, lift.x, lift.y)
	ns.Wheel.SetEntry(lift.set, lift.i, nil)
end

function Book.LiftTick()
	if not lifted then return end

	-- Read while the finger is down: the release may park the pointer elsewhere. Wheel lifts also land on quick buttons
	-- (a ring) and open world (the new button's outline); quick lifts keep moving their own button.
	if IsMouseButtonDown("LeftButton") then
		lifted.up, lifted.x, lifted.y = 0, cursorUnits()
		lifted.armed = Book.OverPill()
		lifted.hot, lifted.quick = nil, nil
		if not lifted.armed then lifted.hot, lifted.quick = hotButton(lifted.wheel) end
		lifted.world = lifted.wheel and not lifted.hot and not lifted.armed and ns.Buttons ~= nil and overWorld()
	else
		lifted.up = lifted.up + 1
	end
	local over = lifted.hot
	hot:SetShown(over ~= nil)
	spot:SetShown(lifted.world and true or false)
	if lifted.world then
		spot:SetSize(quickSize(), quickSize())
		spot:ClearAllPoints()
		spot:SetPoint("CENTER", UIParent, "TOPLEFT", lifted.x, -lifted.y)
	end
	if over then
		local k = over:GetEffectiveScale() / UIParent:GetEffectiveScale()
		local bx, by = over:GetCenter()
		local d = over:GetWidth() * k * HOT_GROW
		hot:SetSize(d, d)
		hot:ClearAllPoints()
		hot:SetPoint("CENTER", UIParent, "BOTTOMLEFT", bx * k, by * k)
	end
	if lifted.up < 1 then return end

	local lift, armed = lifted, lifted.armed
	lifted = nil
	if lift.source then lift.source:SetAlpha(1) end
	lifter:SetScript("OnUpdate", nil)
	hot:Hide()
	spot:Hide()
	markWheel(false)
	liftHide(lift.open)
	ns.Fire("FWT_SPELLBOOK")
	if InCombatLockdown() then return end
	if armed then return removeLifted(lift) end
	if over and lift.quick and lift.entry then return wheelToQuick(lift, lift.quick) end
	if over and lift.entry then return dropOnWheel(lift, over) end
	if lift.world and lift.entry then return wheelToWorld(lift) end
	if not lift.wheel then moveQuick(lift.i, lift.x, lift.y) end
end

-- lift: { i, entry, wheel = true and set for a wheel button }.
local function startLift(lift)
	build()
	lift.up, lift.open = 0, Book.IsOpen()
	lift.x, lift.y = cursorUnits()
	lifted = lift
	liftShow(ns.Slotless.Icon(lift.entry), not lift.entry)
	markWheel(true)
	lifter:SetScript("OnUpdate", Book.LiftTick)
	-- The wheel opens both rows (Wheel.lua syncGrid asks ns.Spellbook, which asks Book.Active).
	ns.Fire("FWT_SPELLBOOK")
end

ns.Listen("FWT_LIFT", function(i)
	local wheel = ns.Wheel
	local set = wheel and wheel.Own() and wheel.Ap()
	local entry = set and wheel.Entry(set, i)
	if not entry or lifted or drag or InCombatLockdown() then return end

	startLift({ i = i, wheel = true, set = set, entry = entry })
end)

if quickHeader and quickHeader.WrapScript and ns.Buttons then
	for i = 1, ns.Buttons.MAX_QUICK or 0 do
		local button = _G["ForeverywhereTouchQuick" .. i]
		if button then
			button:SetAttribute("fgquick", i)
			quickHeader:WrapScript(button, "OnDragStart", Book.QUICK_DRAG)
		end
	end
	quickHeader:HookScript("OnAttributeChanged", function(_, name, value)
		if not (name == "lift" and value) then return end

		if not lifted then
			-- The button being dragged dims where it is (SetAlpha: allowed on a protected frame).
			local source = _G["ForeverywhereTouchQuick" .. value]
			startLift({ i = value, entry = ns.Buttons.QuickEntry(value), source = source })
			if source then source:SetAlpha(LIFT_DIM) end
		end
		-- Cleared so the next lift of the same button changes the attribute again.
		if not InCombatLockdown() then quickHeader:SetAttribute("lift", nil) end
	end)
	ns.Listen("FWT_EDIT", function(on)
		ns.AfterCombat("quick:editing", function() quickHeader:SetAttribute("editing", on and 1 or 0) end)
	end)
	ns.Listen("FWT_QUICK", function() if book and book:IsShown() then Book.Paint() end end)
end

-- API -------------------------------------------------------------------------------------------------------------------------

function Book.Frame()
	build()
	return book
end

-- Open, or hidden for a drag from the wheel.
-- The book's right edge with its side tabs, in UIParent units, while it shows; else 0 (closed, or hidden for a wheel drag).
-- Beacon.lua docks it like a window, so the app hides the move stick under it and treats touches there as UI.
function Book.Right()
	if not (book and book:IsShown() and book:GetRight()) then return 0 end

	return (book:GetRight() + L.tab) * book:GetEffectiveScale() / UIParent:GetEffectiveScale()
end

-- Open, or hidden only for a drag (from the book, or a lift with the book open): the wheel keeps both rows.
function Book.Active() return not not (book and (book:IsShown() or drag or lifted)) end

-- A wheel or quick button lifted (our own drag, nothing on the cursor).
function Book.Lifting() return lifted ~= nil end

function Book.IsOpen() return not not (book and book:IsShown()) end

function Book.Open()
	build()
	if ns.Hub and ns.Hub.IsOpen() then ns.Hub.Close() end
	place()
	current, memory = "spellbook", {}
	if book:IsShown() then Book.Paint() end
	book:Show()
	return true
end

-- cancel: the close button. A pick in progress ends and the Buttons page comes back.
function Book.Close(cancel)
	if not book then return end

	book:Hide()
	if cancel and Actions.Picking() then
		Actions.Pick()
		if ns.Hub then ns.Hub.Open("buttons") end
	end
end

function Book.Toggle()
	if Book.IsOpen() then return Book.Close(true) end

	Book.Open()
end

function Book.frames() return { book = book, scroll = scroll, grid = grid, tool = tool, banner = banner, pill = pill, ghost = ghost, hot = hot, spot = spot, cells = cells, headers = headers, tabs = tabs } end

-- A wheel button changed (a drop, a lift, the migration): the placed markers follow.
ns.Listen("FWT_WHEEL", function() if Book.IsOpen() then Book.Paint() end end)
ns.Listen("PLAYER_REGEN_DISABLED", function()
	if drag then endDrag(false) end
	if book then paintCombat() end
end)
ns.Listen("PLAYER_REGEN_ENABLED", function() if book then paintCombat() end end)
ns.Listen("FWT_PICK", function() if book then paintTitle() end end)
-- A quick button added, removed or renumbered.
ns.Listen("FWT_LAYOUT", function(id) if Book.IsOpen() and tostring(id):find("^quick:") then Book.Paint() end end)
ns.Listen("FWT_SCREEN", function() if Book.IsOpen() then place() Book.Paint() end end)
local function reloadShown() if Book.IsOpen() then Book.Reload() end end
for _, event in ipairs({ "SPELLS_CHANGED", "UPDATE_MACROS", "BAG_UPDATE_DELAYED", "NEW_MOUNT_ADDED", "TOYS_UPDATED" }) do ns.Listen(event, reloadShown) end
