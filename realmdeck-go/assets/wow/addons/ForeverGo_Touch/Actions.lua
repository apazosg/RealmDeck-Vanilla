local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- The Actions library: data for the touch spellbook (Spellbook.lua) and the Buttons page's picker. Sources (api.Spells, Macros,
-- Items, MountsAndToys, Go, Load), rank entries (api.Expand), the wheel map, Describe, Search.
-- Ranks: our buttons are slot-free (Slotless.lua). "Rank N" casts that rank's spell ID and stays at it; "Max Rank" casts by
-- name, so the client picks the highest known rank and a newly learned one needs nothing. ns.char.actions.maxSlots (slot ->
-- name, from when the buttons were action slots) is only read by the one-time migrations.
-- Taint: no frames here, no action slot written.

local PREFIX = "FG:"
local MAX_ACCOUNT = _G.MAX_ACCOUNT_MACROS or 120
local SLOTS, INNER = 12, 5
-- Base spells of the professions; any rank of the same name counts (names are read from the client, so they are localised).
local PROFESSION_IDS = { 2259, 2018, 7411, 4036, 2108, 3908, 2550, 3273, 7620, 2383, 2580, 2575, 2656, 13262, 8613, 25229, 45357, 31252, 51005, 43308, 818 }
-- Active racials. Berserking's subtext is the locale's word for Racial, so a General spell with that subtext is a racial
-- even when its id is not listed (a newer race).
local RACIAL_SPELL = 26297
local RACIAL_IDS = {
	[7744] = true, [20549] = true, [20572] = true, [20577] = true, [20580] = true, [20589] = true, [20594] = true,
	[25046] = true, [26297] = true, [28730] = true, [28880] = true, [33697] = true, [33702] = true, [50613] = true,
	[58984] = true, [59542] = true, [59543] = true, [59544] = true, [59545] = true, [59547] = true, [59548] = true,
	[59752] = true, [68992] = true, [69041] = true, [69046] = true, [69070] = true, [69179] = true, [80483] = true,
	[107079] = true, [121093] = true, [129597] = true, [155145] = true, [202719] = true, [232633] = true,
	[255647] = true, [255654] = true, [256948] = true, [260364] = true, [265221] = true, [265225] = true,
	[274738] = true, [281954] = true, [287712] = true, [291944] = true, [312370] = true, [312411] = true,
	[312425] = true, [312924] = true, [436344] = true,
}

local api = {}
ns.Actions = api

local function spellName(id)
	local get = (C_Spell and C_Spell.GetSpellName) or GetSpellInfo
	return get and id and (get(id)) or nil
end

local function subtext(id)
	local get = (C_Spell and C_Spell.GetSpellSubtext) or GetSpellSubtext
	return get and id and get(id) or nil
end

local function plain(v)
	if type(v) ~= "string" or (issecretvalue and issecretvalue(v)) then return nil end
	return v
end

-- ponytail: an unlisted racial stays under Class until a listed racial's subtext has loaded. That subtext is the
-- locale's word for Racial; RequestLoadSpellData on Berserking fills it for the next read.
local function racialMark(book)
	local sub = plain(subtext(RACIAL_SPELL))
	if not sub then
		for _, s in ipairs(book) do
			if RACIAL_IDS[s.id] then sub = plain(subtext(s.id)) end
			if sub then break end
		end
	end
	if not sub and C_Spell and C_Spell.RequestLoadSpellData then C_Spell.RequestLoadSpellData(RACIAL_SPELL) end

	return sub and sub:lower() or nil
end

-- "15 Rage" from the spell's first power cost, when the client tells.
local function costText(id)
	local get = (C_Spell and C_Spell.GetSpellPowerCost) or GetSpellPowerCost
	local ok, costs = pcall(get or error, id)
	local cost = ok and type(costs) == "table" and costs[1]
	if not (cost and (cost.cost or 0) > 0) then return nil end

	return cost.cost .. " " .. (cost.name and _G[cost.name] or cost.name or "")
end

local function pickSpell(id)
	local pick = (C_Spell and C_Spell.PickupSpell) or PickupSpell
	if pick and id then pick(id) end
end

local loose = {}

local function store()
	local char = ns.char or loose
	local actions = char.actions or {}
	char.actions = actions
	-- The per-name rank pins and the old picker's auto-advance gave way to per-slot Max records.
	actions.ranks, actions.advance = nil, nil
	actions.maxSlots = actions.maxSlots or {}

	return actions
end

-- Ranks ------------------------------------------------------------------------------------------------------------------

-- The spell id an entry places: a ranked (Max) entry its highest known rank, a rank or plain entry its own id.
function api.SpellFor(entry)
	local ranks = entry.ranks
	return ranks and ranks[#ranks].id or entry.spell
end

-- action slot -> spell name, for slots placed as Max Rank before the buttons went slot-free (read by the migrations).
function api.MaxSlots() return store().maxSlots end

-- Sources ----------------------------------------------------------------------------------------------------------------
-- Pure reads of the client. Each entry: { key, name, icon, sub, section, pick(), and spell/ranks, macro, item or entry }.

local function professionNames()
	local names = {}
	for _, id in ipairs(PROFESSION_IDS) do
		local name = spellName(id)
		if name then names[name] = true end
	end

	return names
end

-- Every castable spellbook item once: { id, name, icon, line = skill line name, lineIcon, general = first line, prof = profession line }.
local function readBook()
	local out, seen = {}, {}
	local function add(id, name, icon, line, general, prof, lineIcon)
		if not id or seen[id] then return end

		seen[id] = true
		out[#out + 1] = { id = id, name = name or spellName(id), icon = icon, line = line, lineIcon = lineIcon, general = general, prof = prof }
	end
	local book = C_SpellBook
	if book and book.GetNumSpellBookSkillLines then
		local bank = Enum and Enum.SpellBookSpellBank and Enum.SpellBookSpellBank.Player or 0
		local spellType = Enum and Enum.SpellBookItemType and Enum.SpellBookItemType.Spell or 1
		local function scan(first, count, line, general, prof, lineIcon)
			for i = first + 1, first + count do
				local item = book.GetSpellBookItemInfo(i, bank)
				if item and not item.isPassive and not item.isOffSpec and (item.itemType or spellType) == spellType then add(item.spellID, item.name, item.iconID, line, general, prof, lineIcon) end
			end
		end
		for line = 1, book.GetNumSpellBookSkillLines() do
			local skill = book.GetSpellBookSkillLineInfo(line)
			if skill and not skill.offSpecID then scan(skill.itemIndexOffset or 0, skill.numSpellBookItems or 0, skill.name, line == 1, nil, skill.iconID) end
		end
		-- prof1, prof2, archaeology, fishing, cooking, first aid; any may be nil.
		local profs = GetProfessions and { GetProfessions() } or {}
		for i = 1, 6 do
			if profs[i] then
				local name, _, _, _, count, offset = GetProfessionInfo(profs[i])
				if count and offset then scan(offset, count, name, false, true) end
			end
		end
		return out
	end
	if not GetNumSpellTabs then return out end

	for tab = 1, GetNumSpellTabs() do
		local line, lineIcon, offset, count = GetSpellTabInfo(tab)
		for i = offset + 1, offset + count do
			local kind, id = GetSpellBookItemInfo(i, "spell")
			if kind == "SPELL" and not (IsPassiveSpell and IsPassiveSpell(i, "spell")) then
				local name, _, icon = GetSpellInfo(id)
				add(id, name, icon, line, tab == 1, nil, lineIcon)
			end
		end
	end

	return out
end

-- Class, racial and profession entries, one per spell name with its known ranks (lowest first). The book shows them through
-- api.Expand.
function api.Spells()
	local ok, book = pcall(readBook)
	local lists = { class = {}, racial = {}, professions = {} }
	if not ok then return lists end

	local profs, byName, mark = professionNames(), {}, racialMark(book)
	for _, s in ipairs(book) do
		local sub = plain(subtext(s.id))
		local racial = s.general and (RACIAL_IDS[s.id] or mark and sub and sub:lower():find(mark, 1, true))
		local cat = (s.prof or profs[s.name]) and "professions" or racial and "racial" or "class"
		local entry = byName[s.name]
		if not entry then
			entry = { key = "spell:" .. tostring(s.name), name = s.name, icon = s.icon, section = s.line, lineIcon = s.lineIcon, spell = s.id }
			entry.general, entry.ranks = s.general, {}
			byName[s.name] = entry
			local list = lists[cat]
			list[#list + 1] = entry
		end
		local rank = tonumber(sub and sub:match("(%d+)"))
		if rank then entry.ranks[#entry.ranks + 1] = { id = s.id, rank = rank } end
	end
	for _, list in pairs(lists) do
		for _, entry in ipairs(list) do
			table.sort(entry.ranks, function(a, b) return a.rank < b.rank end)
			if #entry.ranks == 0 then entry.ranks = nil end
			if entry.ranks then entry.spell = entry.ranks[#entry.ranks].id end
			entry.sub = costText(entry.spell) or entry.section
			entry.pick = function() pickSpell(api.SpellFor(entry)) end
		end
	end

	return lists
end

function api.Macros()
	local list = {}
	if not GetNumMacros then return list end

	local ok, account, character = pcall(GetNumMacros)
	if not ok then return list end

	local function add(index, section)
		local name, icon = GetMacroInfo(index)
		if not name or name:sub(1, #PREFIX) == PREFIX then return end

		list[#list + 1] = { key = "macro:" .. name, name = name, icon = icon, macro = name, section = section, pick = function() PickupMacro(index) end }
	end
	for i = 1, account or 0 do add(i, _G.GENERAL_MACROS or "Account macros") end
	for i = 1, character or 0 do add(MAX_ACCOUNT + i, _G.CHARACTER_SPECIFIC_MACROS or "Character macros") end

	return list
end

-- Usable bag items (they have a use spell), one row per item with the total count.
function api.Items()
	local list, byId = {}, {}
	local bags = C_Container
	if not (bags and bags.GetContainerNumSlots) then return list end

	local itemSpell = (C_Item and C_Item.GetItemSpell) or GetItemSpell
	local pickItem = (C_Item and C_Item.PickupItem) or PickupItem
	for bag = 0, _G.NUM_BAG_SLOTS or 4 do
		for slot = 1, bags.GetContainerNumSlots(bag) or 0 do
			local info = bags.GetContainerItemInfo(bag, slot)
			local id = info and info.itemID
			if id and byId[id] then byId[id].count = byId[id].count + (info.stackCount or 1) end
			if id and not byId[id] and itemSpell and itemSpell(id) then
				local name = info.itemName or (GetItemInfo and GetItemInfo(id)) or ("Item " .. id)
				local entry = { key = "item:" .. id, name = name, icon = info.iconFileID, item = id, count = info.stackCount or 1, pick = function() pickItem(id) end }
				byId[id] = entry
				list[#list + 1] = entry
			end
		end
	end
	for _, entry in ipairs(list) do entry.sub = "x" .. entry.count end

	return list
end

function api.HasMountsAndToys() return not not ((C_MountJournal and C_MountJournal.GetMountIDs) or (C_ToyBox and C_ToyBox.GetToyFromIndex)) end

function api.MountsAndToys()
	local list = {}
	local journal, box = C_MountJournal, C_ToyBox
	if journal and journal.GetMountIDs then
		for _, mountID in ipairs(journal.GetMountIDs() or {}) do
			local name, spellID, icon, _, _, _, _, _, _, hidden, collected = journal.GetMountInfoByID(mountID)
			if name and collected and not hidden then
				list[#list + 1] = { key = "mount:" .. mountID, alt = "spell:" .. name, name = name, icon = icon, spell = spellID, section = _G.MOUNTS or "Mounts", pick = function() pickSpell(spellID) end }
			end
		end
	end
	if box and box.GetToyFromIndex then
		for i = 1, (box.GetNumFilteredToys or box.GetNumToys)() or 0 do
			local id = box.GetToyFromIndex(i)
			local _, name, icon = box.GetToyInfo(id)
			if name and (not PlayerHasToy or PlayerHasToy(id)) then
				list[#list + 1] = { key = "item:" .. id, name = name, icon = icon, item = id, section = _G.TOY_BOX or "Toys", pick = function() box.PickupToyBoxItem(id) end }
			end
		end
	end

	return list
end

-- Wheel slots ------------------------------------------------------------------------------------------------------------

local function geo() return ns.Wheel and ns.Wheel.GEO or { pages = 4, inner = { n = INNER }, outer = { n = SLOTS - INNER } } end

function api.Pages() return geo().pages or 4 end

function api.SlotShown(i)
	local g = geo()
	return i <= INNER and i <= g.inner.n or i > INNER and i - INNER <= g.outer.n
end

-- The badge key an entry matches (Slotless.Key of what it places).
function api.EntryKey(entry)
	if entry.max then return "max:" .. entry.name end

	return entry.spell and "id:" .. entry.spell or entry.key
end

-- badge key -> "page·slot" for everything on the wheel (the first place wins), from its stored sets: page 1 the main bar or
-- stance set on show.
function api.WheelMap()
	local map, wheel = {}, ns.Wheel
	if not (wheel and wheel.PageSet) then return map end

	for page = 1, api.Pages() do
		local set = wheel.PageSet(page)
		for i = 1, SLOTS do
			local key = api.SlotShown(i) and ns.Slotless.Key(wheel.Entry(set, i))
			if key and not map[key] then map[key] = page .. "·" .. i end
		end
	end

	return map
end

-- Every badge key placed on the wheel (any page or row; map: api.WheelMap()) or on a quick button (ns.Buttons), as a set.
function api.Placed(map)
	local set, buttons = {}, ns.Buttons
	for key in pairs(map or api.WheelMap()) do set[key] = true end
	local n = buttons and ns.char and ns.char.quick and ns.char.quick.n or 0
	for i = 1, n do
		local key = ns.Slotless.Key(buttons.QuickEntry(i))
		if key then set[key] = true end
	end

	return set
end

-- A spell's book entries, newest first: Max Rank (placed by name: the highest known rank, re-placed as ranks are learned), then
-- Rank N ... Rank 1 (each its own spell ID, fixed). One known rank: only the Max entry. Unranked: the entry itself.
function api.Expand(entry)
	local ranks = entry.ranks
	if not ranks then return { entry } end

	local top = ranks[#ranks]
	local max = setmetatable({ max = true, rank = top.rank, spell = top.id }, { __index = entry })
	local out = { max }
	if #ranks < 2 then return out end

	for i = #ranks, 1, -1 do
		local r = ranks[i]
		out[#out + 1] = setmetatable({ rank = r.rank, spell = r.id, ranks = false, pick = function() pickSpell(r.id) end }, { __index = entry })
	end

	return out
end

-- Sections -------------------------------------------------------------------------------------------------------------------

function api.Go()
	local go, list = ns.GoActions, {}
	for _, row in ipairs(go and go.List() or {}) do
		local entry, icon = row.entry, row.icon
		list[#list + 1] = { key = "macro:" .. go.MacroName(entry[1]), name = row.name, icon = icon, entry = entry, section = row.group, pick = function() go.Pickup(entry, icon) end }
	end

	return list
end

-- id -> entries. Mounts & toys only with the journals.
function api.Load()
	local spells = api.Spells()
	local all = { class = spells.class, racial = spells.racial, professions = spells.professions, macros = api.Macros(), items = api.Items(), go = api.Go() }
	if api.HasMountsAndToys() then all.mounts = api.MountsAndToys() end

	return all
end

-- The entries of list whose name holds text (plain, any case).
function api.Search(list, text)
	local out, needle = {}, (text or ""):lower()
	for _, entry in ipairs(list) do
		if entry.name and entry.name:lower():find(needle, 1, true) then out[#out + 1] = entry end
	end

	return out
end

-- Picker ------------------------------------------------------------------------------------------------------------------

local picking

-- name: what the pick is for (the book names it), fn(item) runs on a tap; Pick() ends picking.
function api.Pick(name, fn)
	picking = fn and { name = name, fn = fn } or nil
	ns.Fire("FWT_PICK", picking and name)
end

function api.Picking() return picking and picking.name end

-- A tap while picking: ends the pick and runs its callback. False when nothing is being picked.
function api.Use(item)
	if not (picking and item) then return false end

	local fn = picking.fn
	api.Pick()
	fn(item)
	return true
end

-- What a fixed button stores for an item: { kind = "spell", spell } or { kind = "macro", macro }, plus name and icon. A Go action
-- becomes its per-character macro (out of combat; nil when the macro slots are full). Items, mounts and toys: nil.
function api.Describe(item)
	if item.spell and not item.item then return { kind = "spell", spell = api.SpellFor(item), name = item.name, icon = item.icon } end

	local macro = item.macro or (item.entry and ns.GoActions and ns.GoActions.EnsureMacro(item.entry, item.icon))
	if macro then return { kind = "macro", macro = macro, name = item.name, icon = item.icon } end
end
