local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- Quick buttons (real action buttons, per character), pet cluster, stance row, Menu and Bags buttons and the menu rail, and
-- the Blizzard icons drawn under the Android Jump / Use / mic keys. Every control is registered as an ns.Element (EditMode
-- moves them); Menu, Bags, the stance row, Jump and the mic are linked to the wheel cluster (ns.Link). Every round button
-- wears ns.Slot (Wheel.lua), the gamepad crossbar's circle slot.
-- Pattern: ConsolePort Petring (pet ring), BLIZZ PetActionBar.lua (the stock bar drives its buttons; we call the same button
-- methods from the pet events), BLIZZ StanceBar.lua (GetShapeshiftFormInfo / GetShapeshiftFormCooldown).

local Slot = ns.Slot
local ICON_CROP = 0.07
local MAX_QUICK, PET_SLOTS = 24, 10
-- slot and gap are the defaults of the grid's per-character size and spacing (ns.char.quick.slot / .gap, dp).
local QUICK = { slot = 32, gap = 6, rows = 6, x = 218, y = 16 }
-- .49 and earlier: quick button i held action slot OLD_BASE + i (MultiBarLeft's page). Read once by the migration, never again.
local OLD_BASE = 36
local PET = { r = 44, slot = 26, portrait = 40 }
local SIZE = 44
-- Use has none: it lies over the main button. Jump is the crossbar's reserved Jump slot (SpecialActionIcon on the black disc); the
-- mic is Blizzard's voice chat button glyph, small on the black disc.
local KEY_ICONS = {
	JUMP = { atlas = "gamepad-ability-icon-jump", texture = [[Interface\Icons\Ability_Rogue_Sprint]] },
	MIC = { atlas = "chatframe-button-icon-voicechat", inset = 0.22 },
	CHAT = { texture = [[Interface\ChatFrame\UI-ChatIcon-Chat-Up]], inset = 0.2 },
}
local KEY_FILL = { JUMP = 0.9, MIC = 1, CHAT = 1 }
-- Menu: the settings cog of Blizzard's dropdown settings button (SharedUIPanelTemplates.xml), Bags: the gamepad radial's bag glyph.
-- Both on the black disc of a reserved crossbar slot.
local MENU_ATLAS, MENU_FILE, MENU_INSET = "questlog-icon-setting", [[Interface\Icons\INV_Misc_Gear_01]], 0.2
-- The cog's measured centre (alpha centroid of questlogframe.blp 15x16 at 7.52, 7.84; questlogframe2x.blp 30x32 at 15.03, 15.77):
-- about 0.8% of the glyph above its box centre, so it moves down that much (0.6 d tall at MENU_INSET 0.2: -0.005 d).
local MENU_DY = -0.005
local BAGS_ATLAS, BAGS_FILE, BAGS_INSET = "gamepad-radial-icon-bags", [[Interface\Icons\INV_Misc_Bag_08]], 0.14
-- Linked cluster spots, dp from the main button's centre (x right, y up), each >= 4 dp from its neighbours.
local LINKED = { menu = { 59, -79 }, bags = { 8, -77 }, MIC = { -64, -82 } }
-- (menu rail below) a full-height ButtonFrameTemplate window on the right, rows in 2 columns, Game Menu across the bottom (dp).
-- Close: Blizzard's close button at 1.5x in a 44 dp target.
local MENU_DP = 32
local PET_UPDATE_EVENTS = { "PET_BAR_UPDATE", "UNIT_PET", "UNIT_FLAGS", "PET_UI_UPDATE", "PET_BAR_UPDATE_USABLE", "PLAYER_CONTROL_LOST", "PLAYER_CONTROL_GAINED", "UPDATE_VEHICLE_ACTIONBAR" }

local api = { MAX_QUICK = MAX_QUICK }
ns.Buttons = api

local editing = false

local function anchor(frame, place)
	local point, scale = place.point or "CENTER", place.scale or 1
	local x, y = ns.Dp(place.x or 0), ns.Dp(place.y or 0)
	if point:find("RIGHT") then x = -x end
	if point:find("TOP") then y = -y end
	frame:SetScale(scale)
	frame:ClearAllPoints()
	frame:SetPoint(point, UIParent, point, x / scale, y / scale)
end

local function crop(icon) icon:SetTexCoord(ICON_CROP, 1 - ICON_CROP, ICON_CROP, 1 - ICON_CROP) end

-- A linked place (ns.Link, Wheel.lua) follows the wheel; an old screen place still lands where it was saved.
local function put(frame, place, point)
	if place.link and ns.Link then return ns.Link.Anchor(frame, place, point) end

	anchor(frame, place)
end

local function linkAdd(id) if ns.Link then ns.Link.Add(id) end end

local function hasAtlas(name)
	if not (C_Texture and C_Texture.GetAtlasInfo) then return false end

	local ok, info = pcall(C_Texture.GetAtlasInfo, name)
	return ok and type(info) == "table"
end

local function sizeSlot(frame, d, iconInset)
	frame:SetSize(d, d)
	Slot.Size(frame, d, iconInset, frame.iconDy)
	if frame.AutoCastOverlay then frame.AutoCastOverlay:SetSize(d, d) end
end

-- Quick buttons ------------------------------------------------------------------------------------------------------

local quickHeader = CreateFrame("Frame", "ForeverywhereTouchQuick", ns.Secure, "SecureHandlerStateTemplate")
quickHeader:SetSize(1, 1)
quickHeader:SetPoint("CENTER", UIParent)

local quick, quickDefs, quickRegistered = {}, {}, {}

local function quickCount() return ns.char and ns.char.quick.n or 0 end

-- Quick button i's entry (Slotless): ns.char.quick.list[i], one plain table per button; its place is ns.char.layout["quick:i"].
-- quick.v counts every change (a sync can tell which side is newer).
local function quickList()
	local q = ns.char and ns.char.quick
	if not q then return {} end

	q.list = type(q.list) == "table" and q.list or {}
	return q.list
end

-- Every quick data change (set, remove, migration): the version for the sync, and saved data not yet on disk (ns.Dirty).
local function changed()
	if not ns.char then return end

	ns.char.quick.v = (ns.char.quick.v or 0) + 1
	ns.Dirty(true)
end

-- Slot-free (Slotless.lua): attributes from the entry, never an action slot. A native drop on one stores it here.
for i = 1, MAX_QUICK do
	local button = ns.Slotless.Make("ForeverywhereTouchQuick" .. i, quickHeader, function(_, entry) api.SetQuick(i, entry) end)
	button.fgQuick = i
	button:Hide()
	quick[i] = button
end

function api.QuickEntry(i) return quickList()[i] end

-- Gives quick button i an entry (nil empties it). Out of combat only: false in combat, nothing changed.
function api.SetQuick(i, entry)
	if not ns.char or InCombatLockdown() or not quick[i] then return false end

	quickList()[i] = entry
	ns.Slotless.Set(quick[i], entry)
	changed()
	ns.Fire("FWT_QUICK", i)

	return true
end

local function quickId(i) return "quick:" .. i end

function api.QuickGrid()
	local q = ns.char and ns.char.quick or {}

	return { slot = q.slot or QUICK.slot, gap = q.gap or QUICK.gap }
end

function api.quickDefault(i)
	local col, row = math.floor((i - 1) / QUICK.rows), (i - 1) % QUICK.rows
	local grid = api.QuickGrid()
	local pitch = grid.slot + grid.gap

	return { point = "BOTTOMRIGHT", x = QUICK.x + col * pitch, y = QUICK.y + row * pitch, scale = 1, visible = true }
end

local function applyQuick(i, place)
	local button = quick[i]
	sizeSlot(button, ns.Dp(api.QuickGrid().slot))
	anchor(button, place)
	button:SetShown(ns.On("quickButtons") and i <= quickCount() and place.visible ~= false)
end

local function registerQuick(i)
	local def = quickDefs[i]
	if not def then
		def = {
			id = quickId(i), name = "Quick button " .. i, frame = quick[i], removable = true, minScale = 0.6, maxScale = 1.4,
			default = api.quickDefault(i), apply = function(place) applyQuick(i, place) end,
		}
		quickDefs[i] = def
	end

	-- Core keeps one entry per id and never removes one, so a button removed earlier is put back in the list here.
	local list, listed = ns.Elements(), false
	for k = 1, #list do if list[k] == def then listed = true end end
	if not listed then list[#list + 1] = def end
	quickRegistered[i] = true

	return ns.Element(def)
end

local function refreshQuick()
	for i = 1, MAX_QUICK do
		if quickRegistered[i] then ns.Fire("FWT_LAYOUT", quickId(i)) end
	end
end

-- key "slot" or "gap" (dp). Buttons still on their default place move with the new spacing; moved ones keep their place.
function api.SetQuickGrid(key, value)
	if not ns.char or (key ~= "slot" and key ~= "gap") then return false end

	ns.char.quick[key] = value
	ns.Dirty(true)
	for i, def in pairs(quickDefs) do def.default = api.quickDefault(i) end
	refreshQuick()
end

-- A new quick button, holding entry (nil: empty, the hub's "How many" fills it later). Out of combat only.
function ns.AddQuick(entry)
	local n = quickCount()
	if not ns.char or n >= MAX_QUICK or InCombatLockdown() then return false end

	ns.char.quick.n = n + 1
	ns.Dirty(true)
	quickList()[n + 1] = nil
	api.SetQuick(n + 1, entry)
	registerQuick(n + 1)
	ns.Fire("FWT_LAYOUT", quickId(n + 1))

	return n + 1
end

-- Removes button i: later buttons renumber down, each keeping its entry and place together, so nothing else moves on screen.
function ns.RemoveQuick(i)
	local n = quickCount()
	if not ns.char or type(i) ~= "number" or i < 1 or i > n or InCombatLockdown() then return false end

	local list = quickList()
	for j = i, n - 1 do
		ns.char.layout[quickId(j)] = ns.Place(quickId(j + 1))
		list[j] = list[j + 1]
		ns.Slotless.Set(quick[j], list[j])
		ns.Fire("FWT_LAYOUT", quickId(j))
	end
	list[n] = nil
	ns.Slotless.Clear(quick[n])
	changed()
	ns.char.layout[quickId(n)] = nil
	ns.char.quick.n = n - 1
	ns.Dirty(true)
	-- Outside Edit Mode a kept draft's quick places refer to the old numbering: they go (Edit Mode renumbers its own).
	local draft = not editing and ns.char.draft
	if type(draft) == "table" and type(draft.layout) == "table" then
		for id in pairs(draft.layout) do if id:match("^quick:") then draft.layout[id] = nil end end
	end
	quickRegistered[n] = false

	local list, def = ns.Elements(), quickDefs[n]
	for k = #list, 1, -1 do if list[k] == def then table.remove(list, k) end end
	ns.Fire("FWT_LAYOUT", quickId(n))

	return true
end

ns.Listen("FWT_READY", function()
	local list = quickList()
	for i = 1, quickCount() do
		registerQuick(i)
		ns.AfterCombat("quick:set" .. i, function() ns.Slotless.Set(quick[i], list[i]) end)
	end
end)

-- One-time migration from the slot buttons of .49 and earlier, once the client has the action bars (any slot filled; a
-- character with none has nothing to carry). Each old slot (OLD_BASE + i, ours) becomes the entry it held, then is emptied
-- through the cursor; a Max Rank record goes with it. Buttons with nothing go. Recorded as ns.char.quick.slotless.
function api.MigrateQuick()
	local q = ns.char and ns.char.quick
	if not q or q.slotless or InCombatLockdown() or GetCursorInfo() then return false end
	if not ns.Slotless.BarsLoaded() and quickCount() > 0 then return false end

	-- The wheel reads its old slots first: slot 37-48 is also main bar page 4.
	if ns.Wheel and ns.Wheel.Migrate then ns.Wheel.Migrate() end
	local list, maxSlots = quickList(), ns.Actions and ns.Actions.MaxSlots() or {}
	for i = 1, quickCount() do
		local slot = OLD_BASE + i
		list[i] = ns.Slotless.FromSlot(slot, maxSlots[slot])
		maxSlots[slot] = nil
		if GetActionInfo(slot) then
			pcall((C_ActionBar and C_ActionBar.PickupAction) or PickupAction, slot)
			ClearCursor()
		end
	end
	q.slotless = 1
	for i = quickCount(), 1, -1 do
		if list[i] then ns.Slotless.Set(quick[i], list[i]) else ns.RemoveQuick(i) end
	end
	changed()

	return true
end

local function migrate() if api.MigrateQuick() then ns.Fire("FWT_QUICK") end end
ns.Listen("PLAYER_ENTERING_WORLD", function() ns.AfterCombat("quick:migrate", migrate) end)
ns.Listen("ACTIONBAR_SLOT_CHANGED", function()
	if ns.char and not ns.char.quick.slotless and not InCombatLockdown() then migrate() end
end)

-- Pet cluster --------------------------------------------------------------------------------------------------------

-- Slot k on a ring, slot 1 at 12 o'clock, clockwise. dp from the ring centre.
function api.petSlots(r, count)
	local out = {}
	for k = 1, count do
		local angle = math.rad(90 - 360 * (k - 1) / count)
		out[k] = { x = r * math.cos(angle), y = r * math.sin(angle) }
	end

	return out
end

local petRoot = CreateFrame("Frame", "ForeverywhereTouchPet", ns.Secure)
local petPortrait = Slot.Skin(petRoot).icon

local pet = {}
local petSlots = api.petSlots(PET.r, PET_SLOTS)

for i = 1, PET_SLOTS do
	local ok, button = pcall(CreateFrame, "CheckButton", "ForeverywhereTouchPet" .. i, petRoot, "PetActionButtonTemplate")
	if ok then
		button:SetID(i)
		button.index = i
		Slot.SkinAction(button)
		pet[i] = button
	end
end

-- Pet action buttons are protected: an empty slot goes by alpha at once (allowed in combat) and is hidden after combat.
local function showPetSlots()
	for i, button in pairs(pet) do
		local name = GetPetActionInfo(i)
		if not Slot.Secret(name) then button:SetShown(name ~= nil) end
	end
end

local function updatePet()
	if not petRoot:IsShown() then return end

	SetPortraitTexture(petPortrait, "pet")
	for i, button in pairs(pet) do
		pcall(button.UpdateButtonState, button)
		local name = GetPetActionInfo(i)
		if not Slot.Secret(name) then button:SetAlpha(name ~= nil and 1 or 0) end
		Slot.SetCooldown(button.cooldown, GetPetActionCooldown(i))
	end
	ns.AfterCombat("pet:slots", showPetSlots)
end

petRoot:HookScript("OnShow", updatePet)
for _, event in ipairs(PET_UPDATE_EVENTS) do ns.Listen(event, updatePet) end
ns.Listen("PET_BAR_UPDATE_COOLDOWN", updatePet)
ns.Listen("UNIT_PORTRAIT_UPDATE", updatePet)
ns.Listen("UNIT_MODEL_CHANGED", updatePet)

-- PetActionBarMixin:OnUpdate's range poll, which runs only for the stock bar's own buttons: the native dot on ours. A child
-- frame of ours, so it stops while the pet cluster is hidden.
local petRange, rangeWait = CreateFrame("Frame", nil, petRoot), 0
petRange:SetScript("OnUpdate", function(_, elapsed)
	rangeWait = rangeWait - elapsed
	if rangeWait > 0 or not ActionButton_UpdateRangeIndicator then return end

	rangeWait = TOOLTIP_UPDATE_TIME or 0.2
	for i, button in pairs(pet) do
		local checksRange, inRange = select(8, GetPetActionInfo(i))
		if not Slot.Secret(checksRange, inRange) then ActionButton_UpdateRangeIndicator(button, checksRange, inRange) end
	end
end)

function api.petCondition(wanted, forced)
	if not wanted then return forced and "show" or "hide" end

	return forced and "show" or "[pet] show; hide"
end

local function applyPet(place)
	local d = ns.Dp(PET.slot)
	local box = 2 * ns.Dp(PET.r) + d
	petRoot:SetSize(box, box)
	Slot.Size(petRoot, ns.Dp(PET.portrait))
	for i, button in pairs(pet) do
		sizeSlot(button, d)
		button:ClearAllPoints()
		button:SetPoint("CENTER", petRoot, "CENTER", ns.Dp(petSlots[i].x), ns.Dp(petSlots[i].y))
	end
	anchor(petRoot, place)

	local option = ns.On("petCluster")
	RegisterStateDriver(petRoot, "visibility", api.petCondition(option and place.visible ~= false, editing and option))
end

ns.Element({
	id = "pet", name = "Pet", frame = petRoot, minScale = 0.6, maxScale = 1.4, apply = applyPet,
	default = { point = "TOPRIGHT", x = 8, y = 120, scale = 1, visible = true },
})

-- Shared round-button helpers -----------------------------------------------------------------------------------------

local function roundButton(name, setIcon, template, parent)
	local button = CreateFrame("Button", name, parent or ns.Secure, template)
	button.icon = Slot.Skin(button).icon
	setIcon(button.icon)

	return button
end

-- A glyph on the black disc (atlas, inset share) or, without the atlas, a cropped full icon.
local function paintGlyph(button, atlas, file, share)
	if hasAtlas(atlas) then
		button.icon:SetAtlas(atlas)
		button.iconInset = share
		Slot.Empty(button, true)
		return
	end

	button.icon:SetTexture(file)
	crop(button.icon)
	button.iconInset = 0
	Slot.Empty(button, false)
end

-- SecureActionButton_OnClick (SecureTemplates.lua) acts on the down click when the "useOnKeyDown" attribute, or else the
-- ActionButtonUseKeyDown CVar (client default 1; also our Cast on press option), says so. Addon buttons never get isSecureAction,
-- so a button registered for LeftButtonUp alone never acted with that CVar on. These buttons act on release, exactly once.
local onRelease = ns.Slotless.Release

-- Click the live Blizzard button when it exists. Otherwise a macro: /click resolves later, or the caller's fallback.
local function bindSecure(button, names, macro)
	for i = 1, #names do
		local frame = _G[names[i]]
		if frame then
			button:SetAttribute("type", "click")
			button:SetAttribute("clickbutton", frame)
			return
		end
	end

	button:SetAttribute("type", "macro")
	button:SetAttribute("macrotext", macro or ("/click " .. table.concat(names, "\n/click ")))
end

-- A round button linked to the wheel cluster (Edit Mode moves it relative to the main button; Reset brings it back).
local function linkedElement(id, name, button, size, spot)
	linkAdd(id)

	return ns.Element({
		id = id, name = name, frame = button, minScale = 0.6, maxScale = 1.4, link = "wheel",
		default = { link = "wheel", x = spot[1], y = spot[2], scale = 1, visible = true },
		apply = function(place)
			sizeSlot(button, ns.Dp(size), button.iconInset)
			put(button, place)
			button:SetShown(place.visible ~= false)
		end,
	})
end

local menu = roundButton("ForeverywhereTouchMenu", function() end, "SecureHandlerClickTemplate")
paintGlyph(menu, MENU_ATLAS, MENU_FILE, MENU_INSET)
if menu.icon:GetAtlas() == MENU_ATLAS then menu.iconDy = MENU_DY end
linkedElement("menu", "Menu", menu, MENU_DP, LINKED.menu)

-- Bags runs the B key's own binding body (Bindings_Camelot.xml OPENALLBAGS: ToggleAllBags()) as a secure macro. A "click" on
-- MainMenuBarBackpackButton did nothing: SECURE_ACTIONS.click hands it to Button:Click on that ItemButton, whose OnClick chain
-- (QuickKeybind, then BagSlotOnClick: PutItemInBackpack, else ToggleBag) runs on a button Hud.lua parks on a hidden frame,
-- and Click itself is refused on a frame with the ScriptedInput forbidden aspect. ToggleAllBags needs neither and works in combat.
-- The rest is what the menu rail opens. Camelot shows SpellbookMicroButton and TalentMicroButton, not PlayerSpellsMicroButton.
-- SocialsMicroButton is absent and QuickJoin is mainline-only; GuildMicroButton is the social button. The micro menu has no
-- map button, so that one runs ToggleWorldMap.
local PANELS = {
	{ id = "character", frame = "Character", name = "Character", icon = [[Interface\Icons\INV_Misc_Head_Human_01]], names = { "CharacterMicroButton" } },
	{ id = "spellbook", frame = "Spellbook", name = "Spellbook", icon = [[Interface\Icons\INV_Misc_Book_09]], names = { "SpellbookMicroButton", "PlayerSpellsMicroButton" } },
	{ id = "professions", frame = "Professions", name = "Professions", icon = [[Interface\Icons\Trade_BlackSmithing]], names = { "ProfessionMicroButton" }, macro = "/run ToggleProfessionsBook()" },
	{ id = "talents", frame = "Talents", name = "Talents", icon = [[Interface\Icons\Ability_Marksmanship]], names = { "TalentMicroButton" } },
	{ id = "map", frame = "Map", name = "Map", icon = [[Interface\Icons\INV_Misc_Map_01]], names = { "WorldMapMicroButton", "MiniMapWorldMapButton" }, macro = "/run ToggleWorldMap()" },
	{ id = "quest", frame = "Quest", name = "Quest Log", icon = [[Interface\Icons\INV_Letter_15]], names = { "QuestLogMicroButton" } },
	{ id = "social", frame = "Social", name = "Social", icon = [[Interface\Icons\INV_Misc_GroupLooking]], names = { "SocialsMicroButton", "QuickJoinToastButton", "GuildMicroButton" } },
	{ id = "lfg", frame = "LFG", name = "LFG", icon = [[Interface\Icons\INV_Misc_GroupNeedMore]], names = { "LFDMicroButton", "LFGMicroButton" } },
	{ id = "gamemenu", frame = "GameMenu", name = "Game Menu", icon = [[Interface\Icons\INV_Misc_Note_01]], names = { "MainMenuMicroButton" } },
}

local bags = roundButton("ForeverywhereTouchBags", function() end, "SecureActionButtonTemplate")
paintGlyph(bags, BAGS_ATLAS, BAGS_FILE, BAGS_INSET)
onRelease(bags)
bindSecure(bags, {}, "/run ToggleAllBags()")
linkedElement("bags", "Bags", bags, SIZE, LINKED.bags)

-- Menu rail ----------------------------------------------------------------------------------------------------------------
-- Design B: no window. The Menu cog opens ONE scrollable column of round controller slots (ns.Slot: gold circle border, drop
-- shadow, CircleMask, the entry's icon inside) down the right edge, 40 dp each with 6 dp gaps, from just under the top safe edge
-- to just above the cog, top to bottom: ForeverGo, Character ... Game Menu. Each slot has its name to its left, always visible, gold with a
-- shadow. Behind the column a scrim fades from transparent to 82% black at the right edge (a texture: touches pass through to
-- the tap-outside catcher). The UI underneath stays visible and untouched: the rail (DIALOG strata, above the cluster) and the
-- full-screen tap catcher swallow the touches. Plain show and hide, no animation.
-- Scrolling: a vertical drag on the column scrolls it (polled in OnUpdate like Quests.lua's list); a short tap still activates the
-- button under the finger, a drag of more than RAIL.slop dp scrolls instead and disables the buttons until the finger is up, so
-- the release does not activate. Out of combat only, which is fine: the rail closes in combat.
-- Combat: the rail lives under a secure parent with the state driver "[combat] hide; show", so it vanishes the moment combat
-- starts. PLAYER_REGEN_DISABLED marks it closed (ns.railOpen false); the rail frame is hidden after combat (ns.AfterCombat) so it
-- does not reappear when the driver shows its parent again. Opening is out of combat only, and so is the tap-outside catcher.
-- What each button runs (SecureActionButton type "click" on the live micro button: its OnClick only needs the button enabled,
-- not shown, so the parked micro menu still works, and the click stays secure, which keeps CharacterFrame untainted):
--   Character, Talents, Quest Log, Social (GuildMicroButton), Group Finder (LFDMicroButton), Collections, Legacy Talents,
--   Achievements, Adventure Guide (EJMicroButton): click. The last four show only while their micro button exists.
--   Professions: ProfessionMicroButton, else a macro running ToggleProfessionsBook.
--   World Map: the client has no map micro button, so a macro running ToggleWorldMap (the TOGGLEWORLDMAP binding's body).
--   Game Menu: MainMenuMicroButton's OnClick returns unless self:IsMouseOver(), never true for a click passed on from our button,
--   so the post-click snippet shows GameMenuFrame through a frame ref instead (secure, out of combat only: a restricted handle may
--   not show an unprotected frame in combat). In combat it only closes the rail; Back (Esc) works.
--   Spellbook: no secure action; PostClick opens our touch spellbook (ns.Book, Spellbook.lua). Blizzard's stays on its key.
--   ForeverGo (the crest): no secure action; PostClick opens the settings hub (ns.Hub.Open, its last page).
local EXTRAS = {
	collections = { id = "collections", frame = "Collections", name = "Collections", icon = [[Interface\Icons\Ability_Mount_RidingHorse]], names = { "CollectionsMicroButton" } },
	legacy = { id = "legacy", frame = "Legacy", name = "Legacy Talents", icon = [[Interface\Icons\INV_Shield_06]], names = { "LegacyMicroButton" } },
	achievements = { id = "achievements", frame = "Achievements", name = "Achievements", icon = [[Interface\Icons\Achievement_General]], names = { "AchievementMicroButton" } },
	guide = { id = "guide", frame = "Guide", name = "Adventure Guide", icon = [[Interface\Icons\INV_Misc_Book_11]], names = { "EJMicroButton" } },
}
-- ForeverGo crest (from the launcher icon), 64x64 uncompressed 32-bit TGA.
local CREST = [[Interface\AddOns\ForeverGo\Crest]]
local FOREVERGO = { id = "forevergo", frame = "ForeverGo", name = "ForeverGo", icon = CREST, names = {} }
local specs = { forevergo = FOREVERGO }
for id, spec in pairs(EXTRAS) do specs[id] = spec end
local NO_BINDING = { forevergo = true, gamemenu = true, spellbook = true }
for i = 1, #PANELS do specs[PANELS[i].id] = PANELS[i] end
local LABELS = { map = "World Map", lfg = "Group Finder" }
-- dp. top = distance under the top safe edge, bottom = distance over the cog, label = room for the names left of the slot,
-- slop = drag distance that turns a tap into a scroll, bar = scrollbar width, minThumb = its shortest thumb.
local RAIL = {
	size = 48, gap = 6, top = 6, bottom = 6, labelGap = 8, label = 180, slop = 8, bar = 4, minThumb = 24,
	scrim = 0.45, fade = 0.73, strata = "DIALOG", level = 20,
}
local RAIL_IDS = { "forevergo", "character", "spellbook", "professions", "talents", "map", "quest", "achievements", "social", "lfg", "guide", "collections", "legacy", "gamemenu" }
local HIDE_SNIPPET = "control:Hide()"
local GAME_MENU_SNIPPET = [[
	control:Hide()
	local menu = control:GetFrameRef("gamemenu")
	if menu and not PlayerInCombat() then menu:Show(true) end
]]

local railParent = CreateFrame("Frame", "ForeverywhereTouchMenuRailParent", ns.Secure, "SecureHandlerStateTemplate")
railParent:SetAllPoints(UIParent)
RegisterStateDriver(railParent, "visibility", "[combat] hide; show")

local rail = CreateFrame("Frame", "ForeverywhereTouchMenuRail", railParent, "SecureHandlerBaseTemplate")
rail:SetAllPoints(UIParent)
rail:SetFrameStrata(RAIL.strata)
rail:SetFrameLevel(RAIL.level)
rail:Hide()

local outside = CreateFrame("Button", "ForeverywhereTouchMenuOutside", UIParent)
outside:SetAllPoints(UIParent)
outside:SetFrameStrata(RAIL.strata)
outside:SetFrameLevel(1)
outside:EnableMouse(true)
outside:RegisterForClicks("AnyUp")
outside:Hide()

-- Behind the column: Blizzard's character-create side vignette (charactercreate-vignette-sides, a 703x1 black fade, 82% at the
-- dark end, 0 from RAIL.fade of its width on), mirrored so the dark end is on the right edge and stretched to the screen height.
-- Its width is the scrim's / RAIL.fade so the fade spans the whole scrim. One smooth texture: stepped colour strips banded at
-- 3.75 px/dp, and this client draws SetGradient as nothing. Sampled on its one texel row (top = bottom) so the rows above and
-- below it in the shared atlas file never bleed in.
-- A frame of its own on UIParent (not under the rail's secure parent, whose "[combat] hide" driver would hide it), DIALOG
-- strata, level under the buttons, above the cluster. Shown and hidden with the rail (OnShow and OnHide below), hidden at once
-- when combat starts. No mouse: touches pass to the tap-outside catcher.
local scrimFrame = CreateFrame("Frame", "ForeverywhereTouchMenuRailScrim", UIParent)
scrimFrame:SetFrameStrata(RAIL.strata)
scrimFrame:SetFrameLevel(RAIL.level)
scrimFrame:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", 0, 0)
scrimFrame:SetPoint("BOTTOMRIGHT", UIParent, "BOTTOMRIGHT", 0, 0)
scrimFrame:Hide()
local VIGNETTE = "charactercreate-vignette-sides"
local scrim = scrimFrame:CreateTexture(nil, "BACKGROUND")
scrim:SetPoint("TOPRIGHT", scrimFrame, "TOPRIGHT", 0, 0)
scrim:SetPoint("BOTTOMRIGHT", scrimFrame, "BOTTOMRIGHT", 0, 0)
if hasAtlas(VIGNETTE) then
	local info = C_Texture.GetAtlasInfo(VIGNETTE)
	local row = (info.topTexCoord + info.bottomTexCoord) / 2
	scrim:SetTexture(info.file)
	scrim:SetTexCoord(info.rightTexCoord, info.leftTexCoord, row, row)
end

local railEntries = {}

-- The column: a ScrollFrame over the entries (its mouse on, so a touch between buttons scrolls instead of closing the rail).
local scroll = CreateFrame("ScrollFrame", "ForeverywhereTouchMenuRailScroll", rail)
local child = CreateFrame("Frame", nil, scroll)
scroll:SetScrollChild(child)
scroll:EnableMouse(true)
scroll:SetFrameStrata(RAIL.strata)
scroll:SetFrameLevel(RAIL.level + 1)
child:SetFrameStrata(RAIL.strata)

-- A thin (4 dp) scrollbar hint just right of the slots, in the safe margin: a dark track and a gold thumb, solid textures (the
-- scrollbar atlases stretch badly at this size). Shown only while the content overflows; no touches.
local strip = CreateFrame("Frame", nil, rail)
local track, thumb = strip:CreateTexture(nil, "ARTWORK"), strip:CreateTexture(nil, "OVERLAY")
track:SetColorTexture(0, 0, 0, 0.4)
thumb:SetColorTexture(0.78, 0.6, 0.2, 0.5)
strip:SetFrameStrata(RAIL.strata)
strip:SetFrameLevel(RAIL.level + 3)
track:SetAllPoints(strip)
thumb:SetPoint("TOPLEFT", strip, "TOPLEFT", 0, 0)
thumb:SetPoint("TOPRIGHT", strip, "TOPRIGHT", 0, 0)
strip:Hide()

local function railRoom() return scroll:GetHeight() or 0 end
local function railMax() return math.max(0, (child:GetHeight() or 0) - railRoom()) end

local function paintBar()
	local room, content, max = railRoom(), child:GetHeight() or 0, railMax()
	strip:SetShown(max > 0)
	if max <= 0 then return end

	local size = math.min(room, math.max(ns.Dp(RAIL.minThumb), room * room / content))
	strip:SetHeight(room)
	thumb:SetHeight(size)
	thumb:ClearAllPoints()
	local drop = -(scroll:GetVerticalScroll() or 0) / max * (room - size)
	thumb:SetPoint("TOPLEFT", strip, "TOPLEFT", 0, drop)
	thumb:SetPoint("TOPRIGHT", strip, "TOPRIGHT", 0, drop)
end

-- Clamped at both ends.
function api.RailScrollTo(y)
	scroll:SetVerticalScroll(math.max(0, math.min(y, railMax())))
	paintBar()
end

local drag, moved = nil, false

local function setEntriesEnabled(on)
	for _, button in pairs(railEntries) do button:SetEnabled(on) end
end

-- One poll: down = finger down, over = it is on the column, y = cursor height in UIParent units. A tap leaves the buttons alone;
-- past RAIL.slop the column follows the finger and the buttons are disabled until it lifts.
function api.RailTrack(down, over, y)
	if not (down and (drag or over)) then
		if moved then setEntriesEnabled(true) end
		drag, moved = nil, false
		return
	end
	if not drag then
		drag = { y = y, from = scroll:GetVerticalScroll() or 0 }
		return
	end
	if not moved and math.abs(y - drag.y) < ns.Dp(RAIL.slop) then return end
	if not moved then
		moved = true
		setEntriesEnabled(false)
	end
	api.RailScrollTo(drag.from + (y - drag.y))
end

local function railWheel(_, delta)
	if InCombatLockdown() then return end
	api.RailScrollTo((scroll:GetVerticalScroll() or 0) - delta * ns.Dp(RAIL.size + RAIL.gap))
end

local function trackTouch(_, mouse)
	if mouse ~= "LeftButton" or InCombatLockdown() then return end
	local _, y = GetCursorPosition()
	api.RailTrack(true, true, y / UIParent:GetEffectiveScale())
end

local function enableRailScroll(frame)
	frame:EnableMouseWheel(true)
	frame:SetScript("OnMouseWheel", railWheel)
	-- Capture both ends even when a quick swipe happens between updates.
	frame:HookScript("OnMouseDown", trackTouch)
	frame:HookScript("OnMouseUp", trackTouch)
end

enableRailScroll(scroll)
scroll:SetScript("OnUpdate", function()
	if InCombatLockdown() then return end

	local _, y = GetCursorPosition()
	api.RailTrack(IsMouseButtonDown and IsMouseButtonDown("LeftButton") and true or false, scroll:IsMouseOver(), y / UIParent:GetEffectiveScale())
end)

-- Mirrors the rail's state: ns.railOpen/menuOpen and FWT_MENU for the HUD.
local function mirror(open)
	if (ns.railOpen or false) == open then return end

	ns.railOpen, ns.menuOpen = open, open
	ns.Fire("FWT_MENU", open)
end

rail:SetScript("OnShow", function()
	if InCombatLockdown() then return end

	outside:Show()
	scrimFrame:Show()
end)
rail:SetScript("OnHide", function()
	if not InCombatLockdown() then api.RailTrack(false) end
	outside:Hide()
	scrimFrame:Hide()
	mirror(false)
end)
outside:SetScript("OnClick", function()
	if InCombatLockdown() then return end

	rail:Hide()
	mirror(false)
end)
ns.Listen("PLAYER_REGEN_DISABLED", function()
	outside:Hide()
	scrimFrame:Hide()
	mirror(false)
end)

-- Clear icons inside the round slot (the Character one is the player's portrait): Blizzard file icons, never the micro menu's own
-- button art (a red "?", a banner), which is square.
local function paintIcon(icon, spec)
	if spec.id == "character" and SetPortraitTexture and pcall(SetPortraitTexture, icon, "player") then return icon:SetTexCoord(0, 1, 0, 1) end

	icon:SetTexture(spec.icon)
	crop(icon)
end

-- A round button: the entry's icon on the slot look, its name to the left. It acts on release (see onRelease); the post-click wrap
-- hides the rail once.
local function makeEntry(spec)
	local game = spec.id == "gamemenu"
	local button = CreateFrame("Button", "ForeverywhereTouchRail" .. spec.frame, child, "SecureActionButtonTemplate")
	button:SetFrameStrata(RAIL.strata)
	button:SetFrameLevel(RAIL.level + 5)
	button.icon = Slot.Skin(button).icon
	Slot.Empty(button, false)
	paintIcon(button.icon, spec)
	button.name = LABELS[spec.id] or spec.name
	button.text = button:CreateFontString(nil, "OVERLAY", "GameFontNormal")
	button.text:SetScale(1.2)
	button.text:SetJustifyH("RIGHT")
	button.text:SetShadowColor(0, 0, 0, 1)
	button.text:SetShadowOffset(1, -1)
	button.text:SetText(button.name)
	local gold = _G.NORMAL_FONT_COLOR
	if gold and gold.GetRGB then button.text:SetTextColor(gold:GetRGB()) end
	onRelease(button)
	enableRailScroll(button)
	SecureHandlerWrapScript(button, "OnClick", rail, "return nil, true", game and GAME_MENU_SNIPPET or HIDE_SNIPPET)
	button:HookScript("PostClick", function()
		mirror(false)
		if game and InCombatLockdown() then ns.Print("Game Menu: press Back in combat.") end
		if spec.id == "forevergo" and ns.Hub then ns.Hub.Open() end
		if spec.id == "spellbook" and ns.Book then ns.Book.Open() end
	end)

	return button
end

local function exists(names)
	for i = 1, #names do
		if _G[names[i]] then return true end
	end
end

-- Creates what is missing and places every entry. Out of combat only (secure buttons).
local function layoutRail()
	local list = {}
	for _, id in ipairs(RAIL_IDS) do
		local spec = specs[id]
		if not EXTRAS[id] or exists(spec.names) then
			railEntries[id] = railEntries[id] or makeEntry(spec)
			if not NO_BINDING[id] then bindSecure(railEntries[id], spec.names, spec.macro) end
			if id == "character" then paintIcon(railEntries[id].icon, spec) end
			list[#list + 1] = railEntries[id]
		else
			if railEntries[id] then railEntries[id]:Hide() end
		end
	end
	if _G.GameMenuFrame then pcall(rail.SetFrameRef, rail, "gamemenu", GameMenuFrame) end

	local g, dp = ns.Grid(), ns.Dp
	local place = ns.Place("menu")
	local side = dp(MENU_DP) * (place.scale or 1)
	local _, cogTop = ns.Link.Rect(place, side, side)
	local top, bottom = g.T + dp(RAIL.top), cogTop - dp(RAIL.bottom)
	local d, step, width = dp(RAIL.size), dp(RAIL.size + RAIL.gap), dp(RAIL.size + RAIL.labelGap + RAIL.label)
	scroll:SetSize(width, bottom - top)
	scroll:ClearAllPoints()
	scroll:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -g.R, -top)
	child:SetSize(width, #list * step - dp(RAIL.gap))
	strip:SetWidth(dp(RAIL.bar))
	strip:ClearAllPoints()
	strip:SetPoint("TOPLEFT", scroll, "TOPRIGHT", dp(2), 0)
	for i, button in ipairs(list) do
		button:SetSize(d, d)
		Slot.Size(button, d)
		button:ClearAllPoints()
		button:SetPoint("TOPRIGHT", child, "TOPRIGHT", 0, -(i - 1) * step)
		button.text:ClearAllPoints()
		button.text:SetPoint("RIGHT", button, "LEFT", -dp(RAIL.labelGap), 0)
		button:Show()
	end
	drag, moved = nil, false
	setEntriesEnabled(true)
	api.RailScrollTo(0)
	local width = g.w * RAIL.scrim
	scrimFrame:SetWidth(width)
	scrim:SetWidth(width / RAIL.fade)
end

-- /fwtouch rail: why the scrim and the rail show or not (strata, level, size, shown, alpha, parents).
function api.RailDebug()
	local function name(frame)
		if not frame then return "nil" end

		local ok, n = pcall(frame.GetName, frame)
		return ok and n or tostring(frame)
	end
	local function str(...) return tostring((...)) end
	local function info(label, frame)
		local l, b, w, h = frame:GetRect()
		return ("%s: shown %s visible %s strata %s level %s alpha %s/%s size %sx%s rect %s,%s parent %s"):format(label, str(frame:IsShown()),
			str(frame:IsVisible()), str(frame:GetFrameStrata()), str(frame:GetFrameLevel()), str(frame:GetAlpha()),
			str(frame:GetEffectiveAlpha()), tostring(w), tostring(h), tostring(l), tostring(b), name(frame:GetParent()))
	end
	return {
		("rail open %s, combat %s, scrim %s"):format(tostring(not not ns.railOpen), tostring(not not InCombatLockdown()), tostring(scrim:GetTexture())),
		info("scrim", scrimFrame), info("rail", rail), info("scroll", scroll), info("outside", outside),
	}
end

api.CREST = CREST
api.rail, api.railParent, api.railEntries, api.railOutside, api.railScrim = rail, railParent, railEntries, outside, scrimFrame
api.railScroll, api.railChild, api.railStrip = scroll, child, strip

local function openRail()
	if InCombatLockdown() or ns.railOpen then return end

	layoutRail()
	mirror(true)
	rail:Show()
end

-- The cog: the secure snippet closes an open rail (works in combat); an insecure post-click opens a closed one, out of combat.
local wasOpen
menu:RegisterForClicks("LeftButtonUp")
menu:SetFrameRef("rail", rail)
menu:SetAttribute("_onclick", [[
	local rail = self:GetFrameRef("rail")
	if rail:IsShown() then rail:Hide() end
]])
menu:SetScript("PreClick", function() wasOpen = rail:IsShown() end)
menu:HookScript("PostClick", function()
	if wasOpen then return mirror(false) end

	openRail()
end)

ns.Listen("FWT_MENU", function(open)
	if open ~= true and open ~= false then return end

	ns.AfterCombat("menurail:show", function()
		if open and not rail:IsShown() then openRail() end
		if not open and rail:IsShown() then rail:Hide() end
	end)
end)

local function queueRail() ns.AfterCombat("menurail:build", layoutRail) end
queueRail()
for _, event in ipairs({ "FWT_READY", "FWT_SCREEN", "PLAYER_ENTERING_WORLD" }) do ns.Listen(event, queueRail) end

-- Android key buttons (Jump, Use, mic) and the stick zone ----------------------------------------------------------------
-- The app owns their touch rects and sends each key's own place in Settings.lua (TouchLayoutStore: point, x, y dp toward the
-- centre, scale, base size in dp). Each key is an Edit Mode element here: a holder the size of the app's rect with the Blizzard
-- icon in the slot look inside (Use has none: it lies over the main button; nor has the stick zone, whose stick the app draws).
-- The app draws no icons. Edit Mode's Save hands a moved or resized key to onSave, which writes ForeverGoDB.keys with a rising stamp. The app reads that from SavedVariables, which reach disk only on a reload or
-- logout, and moves its rect. Until the app has applied the stamp (Settings.lua keysStamp) the holder keeps the saved place.

local KEY_NAMES = { JUMP = "Jump", USE = "Use", MIC = "Voice", STICK = "Movement stick", LATCH = "Shift, Ctrl, Alt", CHAT = "Chat" }
local keyFrames = {}
api.keyFrames = keyFrames

local function keyPlace(t)
	return { point = t.point, x = tonumber(t.x) or 0, y = tonumber(t.y) or 0, scale = tonumber(t.scale) or 1, visible = t.visible ~= false }
end

local function appKeysStamp() return tonumber(ns.app and ns.app.keysStamp) or 0 end

-- ForeverGoDB.keys while its stamp is newer than the one the app applied, else nil.
function api.pendingKeys()
	local saved = ns.db and ns.db.keys
	if type(saved) ~= "table" or (tonumber(saved.stamp) or 0) <= appKeysStamp() then return nil end

	return saved
end

function api.saveKey(key, place)
	local db = ns.db
	if not db then return end

	local saved = type(db.keys) == "table" and db.keys or {}
	saved.stamp = math.max(tonumber(saved.stamp) or 0, appKeysStamp()) + 1
	saved[key] = keyPlace(place)
	db.keys = saved
	ns.Dirty(true)
end

-- A Button for its highlight layer; no mouse, the app owns the touch.
local function keyFace(holder, art)
	local face = CreateFrame("Button", nil, holder)
	face:EnableMouse(false)
	face:SetPoint("CENTER")
	local icon = Slot.Skin(face).icon
	if art.atlas and (hasAtlas(art.atlas) or not art.texture) then icon:SetAtlas(art.atlas) else icon:SetTexture(art.texture) crop(icon) end

	return face
end

local function round(v) return math.floor(v * 10 + 0.5) / 10 end

-- Top-left (UIParent units) of a w x h rect at a screen place (ns.Element's x, y toward the centre).
local function screenRect(place, w, h)
	local W, H = ns.Screen()
	local point, x, y = place.point or "CENTER", ns.Dp(place.x or 0), ns.Dp(place.y or 0)
	local l = point:find("LEFT") and x or point:find("RIGHT") and W - x - w or W / 2 + x - w / 2
	local t = point:find("TOP") and y or point:find("BOTTOM") and H - y - h or H / 2 - y - h / 2

	return l, t
end

-- Width and height at the place's scale. Keys are square; the stick zone sends its own height.
local function keySize(key, place)
	local s = place.scale or 1

	return ns.Dp(key.size) * s, ns.Dp(key.h) * s
end

-- The app's screen place as a linked place (the icon stays over the app's touch rect), and back for the app.
function api.keyLinked(key, place)
	local w, h = keySize(key, place)
	local l, t = screenRect(place, w, h)
	local x, y = ns.Link.Offset(l, t, w, h)

	return { link = "wheel", x = round(x), y = round(y), scale = place.scale or 1, visible = place.visible ~= false }
end

function api.keyScreen(key, place)
	if not place.link then return keyPlace(place) end

	local w, h = keySize(key, place)
	local W, H = ns.Screen()
	local l, t = ns.Link.Rect(place, w, h)
	local right, bottom = l + w / 2 > W / 2, t + h / 2 > H / 2
	local unit = ns.Dp(1)
	local x = right and W - l - w or l
	local y = bottom and H - t - h or t

	return { point = (bottom and "BOTTOM" or "TOP") .. (right and "RIGHT" or "LEFT"), x = round(x / unit), y = round(y / unit), scale = place.scale or 1, visible = place.visible ~= false }
end

-- One source of truth for a key linked to the wheel: it sits where the wheel puts it. When that is not where the app's touch
-- rect is (an old screen place, the wheel moved or reshaped from the hub), the drawn place goes to the app like an Edit Mode
-- save. Edit Mode itself hands places off on Save.
local function close(a, b) return math.abs((tonumber(a) or 0) - b) < 0.5 end
local keysSynced = false

function api.keyDrift(key, place)
	if not (keysSynced and place.link) or (ns.EditMode and ns.EditMode.IsOpen()) then return end

	local want = api.keyScreen(key, place)
	local pending = api.pendingKeys()
	local have = pending and type(pending[key.key]) == "table" and pending[key.key] or key.app
	if have.point == want.point and close(have.x, want.x) and close(have.y, want.y) and close(have.scale or 1, want.scale) and (have.visible ~= false) == want.visible then return end

	api.saveKey(key.key, want)
end

local function applyKey(key, place)
	local size = ns.Dp(key.size)
	key.frame:SetSize(size, ns.Dp(key.h))
	put(key.frame, place)
	if key.face then
		local d = size * (KEY_FILL[key.key] or 1)
		key.face:SetSize(d, d)
		Slot.Size(key.face, d, KEY_ICONS[key.key].inset)
	end
	key.frame:SetShown(place.visible ~= false)
	api.keyDrift(key, place)
end

-- Jump and the mic are linked to the wheel cluster: Jump under the lower end of both arcs (Wheel.Jump), the mic left of it.
local function keyDefault(entry)
	local spot = LINKED[entry.key]
	local wheel = ns.Wheel
	if entry.key == "JUMP" and wheel and wheel.Jump then
		local jump, geo = wheel.Jump(), wheel.GEO or {}
		spot = { (geo.insetX or 91) - jump.x - jump.size / 2, jump.y + jump.size / 2 - (geo.insetY or 105) }
	end
	if not (spot and ns.Link) then return keyPlace(entry) end

	return { link = "wheel", x = spot[1], y = spot[2], scale = 1, visible = true }
end

local appKeys = ns.app and ns.app.keys
for _, entry in ipairs(type(appKeys) == "table" and appKeys or {}) do
	local name, size = KEY_NAMES[entry.key], tonumber(entry.size)
	if name and size and type(entry.point) == "string" then
		local holder = CreateFrame("Frame", "ForeverywhereTouchKey" .. entry.key, ns.Secure)
		holder:SetFrameStrata("LOW")
		if entry.key == "STICK" then
			local base = holder:CreateTexture(nil, "BACKGROUND")
			base:SetAtlas("gamepad-actionbar-circleslot-dropshadow")
			base:SetAllPoints(holder)
			local ring = holder:CreateTexture(nil, "ARTWORK")
			ring:SetAtlas("gamepad-actionbar-circleslot-border-normal")
			ring:SetAllPoints(holder)
			-- Android draws the moving thumb over this ring.
		end
		local key = { frame = holder, key = entry.key, size = size, h = tonumber(entry.height) or size, app = keyPlace(entry), face = KEY_ICONS[entry.key] and keyFace(holder, KEY_ICONS[entry.key]) }
		local default = keyDefault(entry)
		key.linked = default.link ~= nil
		if key.linked then linkAdd("key:" .. entry.key) end
		key.def = ns.Element({
			id = "key:" .. entry.key, name = name, frame = holder, default = default, link = default.link,
			minScale = tonumber(entry.minScale) or 0.7, maxScale = tonumber(entry.maxScale) or 1.2,
			option = entry.key == "STICK" and { key = "stickLock", label = "Lock stick" } or nil,
			apply = function(place) applyKey(key, place) end, onSave = function(place) api.saveKey(entry.key, api.keyScreen(key, place)) end,
		})
		keyFrames[#keyFrames + 1] = key
	end
end

-- The app sends Jump as Space, the JUMP binding (Bindings_Camelot.xml: JumpOrAscendStart, AscendStop): post-hooks on those two
-- globals press the face like a wheel slot. The mic is Android speech input; nothing reaches the client, so it has no press.
local function pressKey(id, down)
	for _, key in ipairs(keyFrames) do
		local face = key.key == id and key.face
		if face then
			Slot.Press(face, down)
			Slot.Flash(face, down)
			if down then face:LockHighlight() else face:UnlockHighlight() end
		end
	end
end

if JumpOrAscendStart then hooksecurefunc("JumpOrAscendStart", function() pressKey("JUMP", true) end) end
if AscendStop then hooksecurefunc("AscendStop", function() pressKey("JUMP", false) end) end

-- Keys are account-wide: every character follows the saved place the app has not applied yet, else the app's own. A linked key
-- holds that screen place as an offset from the wheel, so its icon stays over the app's touch rect.
-- Before the wheel link, Jump and the mic were saved as screen places. The addon places them from the wheel now, so those old
-- entries would pull the app's touch rects off the icons again at the next save: they go, once per account.
local function migrateKeys()
	local db = ns.db
	if not db or db.keysLinked == 1 then return end

	if type(db.keys) == "table" then
		for _, key in ipairs(keyFrames) do if key.linked then db.keys[key.key] = nil end end
	end
	db.keysLinked = 1
end

local function syncKeyPlaces()
	local char = ns.char
	if not char then return end

	local pending = api.pendingKeys()
	for _, key in ipairs(keyFrames) do
		local saved = pending and pending[key.key]
		local place = type(saved) == "table" and keyPlace(saved) or nil
		if key.linked then place = api.keyLinked(key, place or key.app) end
		char.layout[key.def.id] = place
	end
	keysSynced = true
end

-- Saved places from before the cluster link (screen places) and of removed elements (the chat button, the top shortcut row and
-- its Game Menu button) go once, with any draft holding them.
local RESET_PLACES = { "menu", "bags", "stance", "chat", "character", "spellbook", "talents", "map", "quest", "social", "lfg", "gamemenu", "gear" }

local function migratePlaces()
	local char = ns.char
	if not char or char.buttonPlaces == 4 then return end

	char.layout = char.layout or {}
	for i = 1, #RESET_PLACES do char.layout[RESET_PLACES[i]] = nil end
	char.draft = nil
	char.buttonPlaces = 4
end

ns.Listen("FWT_READY", function()
	migratePlaces()
	migrateKeys()
	syncKeyPlaces()
end)

-- Stance row ---------------------------------------------------------------------------------------------------------------
-- Stances, forms, auras, presences and stealth: a row of 30 dp slots just above the chat, ending where the chat ends (left of
-- the wheel), hidden with fewer than two. Each button casts its form's spell (SecureActionButton type "spell" with the spell
-- ID, as /cast <form>), on release (Slotless.Release). The spells, the count and the row's place change only out
-- of combat (Core applies FWT_LAYOUT after combat); active form, cooldown and usable tint are display only.
-- Blizzard's StanceBar is parked with the other bars by Hud.lua.
local STANCE = { slot = 30, max = 10, chatH = 48, cluster = 16 }
local stanceRoot = CreateFrame("Frame", "ForeverywhereTouchStance", ns.Secure, "SecureHandlerStateTemplate")
stanceRoot:SetSize(1, 1)
local stance = {}
api.stance, api.stanceRoot = stance, stanceRoot

for i = 1, STANCE.max do
	local button = CreateFrame("Button", "ForeverywhereTouchStance" .. i, stanceRoot, "SecureActionButtonTemplate")
	onRelease(button)
	button:SetAttribute("type", "spell")
	button.icon = Slot.Skin(button).icon
	button.cooldown = CreateFrame("Cooldown", nil, button, "CooldownFrameTemplate")
	Slot.Cooldown(button, button.cooldown, 3, true)
	Slot.Empty(button, false)
	ns.Slotless.HoldTip(button, function(self)
		local spell = self:GetAttribute("spell")
		if not spell then return false end

		GameTooltip:SetSpellByID(spell)
	end)
	button:Hide()
	stance[i] = button
end

-- The forms this character has, in Blizzard's StanceBar order: { index, icon, spell }.
function api.stanceForms()
	local out = {}
	local n = GetNumShapeshiftForms and GetNumShapeshiftForms() or 0
	for i = 1, math.min(n, STANCE.max) do
		local icon, _, _, spell = GetShapeshiftFormInfo(i)
		if spell then out[#out + 1] = { index = i, icon = icon, spell = spell } end
	end

	return out
end

-- Linked by the row's bottom-right corner: its right end on the chat's right end (Hud.lua chat rect), its bottom 8 dp over the
-- chat, both as seen with the wheel at its default place.
function api.stanceDefault()
	local wheel = ns.Wheel
	local jump = wheel and wheel.Jump and wheel.Jump()
	local reach = wheel and wheel.Reach and wheel.Reach(wheel.GEO) or 231.1
	local right = math.max(reach, jump and jump.x + jump.size or 0) + STANCE.cluster
	local geo = wheel and wheel.GEO or {}

	return { link = "wheel", x = (geo.insetX or 91) - right, y = 10 + STANCE.chatH + 8 - (geo.insetY or 105), scale = 1, visible = true }
end

local function paintStance()
	for i, button in ipairs(stance) do
		local index = button.formIndex
		if index then
			local icon, active, castable = GetShapeshiftFormInfo(index)
			button.icon:SetTexture(icon)
			-- In combat these may be secret: such an answer keeps the last tint and ring (Slot.Secret).
			if not Slot.Secret(castable) then
				local k = castable and 1 or 0.4
				button.icon:SetVertexColor(k, k, k)
			end
			if not Slot.Secret(active) then Slot.Selected(button, active) end
			if GetShapeshiftFormCooldown then Slot.SetCooldown(button.cooldown, GetShapeshiftFormCooldown(index)) end
		end
	end
end

local function applyStance(place)
	local forms = api.stanceForms()
	local d, gap = ns.Dp(STANCE.slot), ns.Grid().gap
	local n = #forms
	stanceRoot:SetSize(math.max(1, n * d + math.max(0, n - 1) * gap), d)
	for i, button in ipairs(stance) do
		local form = forms[i]
		button.formIndex = form and form.index
		button:SetAttribute("spell", form and form.spell)
		sizeSlot(button, d)
		button:ClearAllPoints()
		button:SetPoint("BOTTOMRIGHT", stanceRoot, "BOTTOMRIGHT", -(n - i) * (d + gap), 0)
		button:SetShown(form ~= nil)
	end
	put(stanceRoot, place, "BOTTOMRIGHT")
	local shown = place.visible ~= false and (n >= 2 or editing)
	RegisterStateDriver(stanceRoot, "visibility", shown and "[petbattle][vehicleui][overridebar] hide; show" or "hide")
	paintStance()
end

linkAdd("stance")
ns.Element({
	id = "stance", name = "Stances", frame = stanceRoot, minScale = 0.6, maxScale = 1.4, link = "wheel", linkPoint = "BOTTOMRIGHT",
	default = api.stanceDefault(), apply = applyStance,
})

for _, event in ipairs({ "UPDATE_SHAPESHIFT_FORMS", "PLAYER_ENTERING_WORLD", "SPELLS_CHANGED" }) do ns.Listen(event, function() ns.Fire("FWT_LAYOUT", "stance") end) end
for _, event in ipairs({ "UPDATE_SHAPESHIFT_FORM", "UPDATE_SHAPESHIFT_COOLDOWN", "UPDATE_SHAPESHIFT_USABLE", "ACTIONBAR_UPDATE_COOLDOWN" }) do ns.Listen(event, paintStance) end

-- Per-button actions -------------------------------------------------------------------------------------------------------
-- ns.char.buttons[id] = { kind = "spell", spell, name, icon } or { kind = "macro", macro, name, icon }: a fixed button that runs
-- a spell or macro in place of its own action (Bags and the three target buttons); absent = its own. Quick buttons are
-- slot-free too (Slotless.lua, api.SetQuick). The cog is never one: it is the way to the hub. Attributes and art change out of
-- combat only.
local CUSTOM = { bags = bags }
for kind, button in pairs(ns.Wheel and ns.Wheel.targets or {}) do CUSTOM["target:" .. kind] = button end
local own = {}

local function buttonConfig()
	local char = ns.char
	if not char then return {} end
	if type(char.buttons) ~= "table" then char.buttons = {} end

	return char.buttons
end

function api.Customizable(id) return CUSTOM[id] ~= nil end

function api.ButtonAction(id) return buttonConfig()[id] end

-- The button's own action and art, read before the first change.
local function snapshot(button)
	local icon, skin = button.icon, rawget(button, "fwtSlot")

	return {
		type = button:GetAttribute("type"), macrotext = button:GetAttribute("macrotext"), atlas = icon:GetAtlas(), texture = icon:GetTexture(),
		coords = { icon:GetTexCoord() }, inset = button.iconInset, empty = skin and skin.backdrop:IsShown(),
	}
end

local function applyAction(id)
	local button, cfg = CUSTOM[id], buttonConfig()[id]
	own[id] = own[id] or snapshot(button)
	local base, icon = own[id], button.icon
	button:SetAttribute("type", cfg and cfg.kind or base.type)
	button:SetAttribute("spell", cfg and cfg.spell or nil)
	button:SetAttribute("macro", cfg and cfg.macro or nil)
	button:SetAttribute("macrotext", not cfg and base.macrotext or nil)
	if cfg then
		icon:SetTexture(cfg.icon)
		crop(icon)
	elseif base.atlas then
		icon:SetAtlas(base.atlas)
	else
		icon:SetTexture(base.texture)
		icon:SetTexCoord(unpack(base.coords))
	end
	button.iconInset = cfg and 0 or base.inset
	Slot.Empty(button, not cfg and base.empty)
	ns.Fire("FWT_LAYOUT", id)
end

-- cfg nil puts the button's own action back.
function api.SetButtonAction(id, cfg)
	if not (CUSTOM[id] and ns.char) then return false end

	buttonConfig()[id] = cfg
	ns.Dirty(true)
	ns.AfterCombat("button:action:" .. id, function() applyAction(id) end)

	return true
end

ns.Listen("FWT_READY", function()
	for id in pairs(CUSTOM) do ns.AfterCombat("button:action:" .. id, function() applyAction(id) end) end
end)

-- Session / options / Edit Mode ----------------------------------------------------------------------------------------

local function refreshAll()
	refreshQuick()
	ns.Fire("FWT_LAYOUT", "pet")
end

ns.Listen("FWT_SETTING", function(key) if key == "quickButtons" or key == "petCluster" then refreshAll() end end)
ns.Listen("FWT_ENABLED", refreshAll)
ns.Listen("FWT_EDIT", function(on)
	editing = not not on
	ns.Fire("FWT_LAYOUT", "pet")
	ns.Fire("FWT_LAYOUT", "stance")
end)
