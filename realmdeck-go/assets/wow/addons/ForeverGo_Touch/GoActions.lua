local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- The Go actions: exactly Forever Controller Tweaks' picker actions (its Actions.lua GAME list), same names, icons and
-- behaviour, each behind a per-character macro "FG:<short>" so it can sit on the Spellwheel or a quick button like any
-- macro. The macro is made when the action is placed (EnsureMacro), never all up front: the character cap is 30.
-- Macros only use secure slash commands or /click of the game's own buttons or ours, never /run (taint). Our buttons
-- below: a button a macro clicks never runs macro text itself (the game drops that /click). Left out: every press-and-hold
-- action (Jump, Interact, Back, Inspect, Look behind, Zoom in, Zoom out); Auto-run (a key binding only); Buy a full stack
-- (the merchant item under the gamepad cursor: touch has none); Peek map (FCT is removing it). CreateMacro, EditMacro and PickupMacro, and our buttons' attributes, run out of combat only.

local PREFIX, ICONS = "FG:", [[Interface\Icons\]]
local POLL = 0.2
local CLICK = { up = "/click %s", both = "/click %s LeftButton 1\n/click %s LeftButton" }

-- FCT's order. { group, short (FG:<short> stays <= 16 chars), label, icon, text = macro body | button = what it clicks
-- (offered only when that button exists), press = "both" (an action button: down and up) }.
local CATALOG = {
	{ "Movement", "Sit", "Sit", "Spell_Nature_Sleep", text = "/sit" },
	{ "Movement", "Stand", "Stand", "Ability_Warrior_Charge", text = "/stand" },

	{ "Targeting", "Enemy", "Target nearest enemy", "Ability_Hunter_SniperShot", text = "/targetenemy" },
	{ "Targeting", "Friend", "Target nearest friend", "Spell_Holy_FlashHeal", text = "/targetfriend" },
	{ "Targeting", "Self", "Target yourself", "Spell_Holy_InnerFire", text = "/target player" },
	{ "Targeting", "Party1", "Target party member 1", "Spell_Holy_PrayerOfHealing02", text = "/target party1" },
	{ "Targeting", "Party2", "Target party member 2", "Spell_Holy_PrayerOfHealing02", text = "/target party2" },
	{ "Targeting", "Party3", "Target party member 3", "Spell_Holy_PrayerOfHealing02", text = "/target party3" },
	{ "Targeting", "Party4", "Target party member 4", "Spell_Holy_PrayerOfHealing02", text = "/target party4" },
	{ "Targeting", "Focus", "Set focus", "Ability_Hunter_SniperShot", text = "/focus" },
	{ "Targeting", "TargetFocus", "Target focus", "Ability_Hunter_SniperShot", text = "/target focus" },
	{ "Targeting", "Assist", "Assist target", "Ability_Warrior_BattleShout", text = "/assist" },
	{ "Targeting", "ClearTarget", "Clear target", "Spell_ChargeNegative", text = "/cleartarget" },
	{ "Targeting", "Ping", "Ping", "Ability_Hunter_Pathfinding", text = "/ping" },
	{ "Targeting", "MarkNext", "Mark next (skull, cross, square... clear)", "INV_Misc_Gem_Variety_01", button = "ForeverGoMarkNext" },

	{ "Combat", "Attack", "Start attack", "Ability_SteelMelee", text = "/startattack" },
	{ "Combat", "StopAttack", "Stop attack", "Spell_ChargeNegative", text = "/stopattack" },
	{ "Combat", "StopCast", "Stop casting", "Spell_Frost_Stun", text = "/stopcasting" },
	{ "Combat", "Cancel", "Cancel (stop cast, ground target, target)", "Spell_Frost_Stun", text = "/stopcasting\n/stopspelltarget\n/cleartarget" },
	{ "Combat", "HealPotion", "Best healing potion", "INV_Potion_54", button = "ForeverGoHealPotion" },
	{ "Combat", "ManaPotion", "Best mana potion", "INV_Potion_76", button = "ForeverGoManaPotion" },
	{ "Combat", "Bandage", "Best bandage", "INV_Misc_Bandage_15", button = "ForeverGoBandage" },
	{ "Combat", "Grenade", "Best grenade", "INV_Misc_Bomb_08", button = "ForeverGoGrenade" },
	{ "Combat", "PetAttack", "Pet attack", "Ability_GhoulFrenzy", text = "/petattack" },
	{ "Combat", "PetFollow", "Pet follow", "Ability_Tracking", text = "/petfollow" },
	{ "Combat", "PetStay", "Pet stay", "Spell_Nature_TimeStop", text = "/petstay" },
	{ "Combat", "PetPassive", "Pet passive", "Ability_Seal", text = "/petpassive" },
	{ "Combat", "PetDefend", "Pet defensive", "Ability_Defend", text = "/petdefensive" },
	{ "Combat", "PetAggro", "Pet aggressive", "Ability_Racial_BloodRage", text = "/petaggressive" },
	{ "Combat", "PetAssist", "Pet assist", "Ability_Hunter_Pet_Assist", text = "/petassist" },
	{ "Combat", "ExtraAction", "Extra action button", "Spell_Nature_WispSplode", button = "ExtraActionButton1", press = "both" },

	{ "Windows", "Bags", "Backpack", "INV_Misc_Bag_08", button = "MainMenuBarBackpackButton" },
	{ "Windows", "Character", "Character", "INV_Chest_Cloth_17", button = "CharacterMicroButton" },
	{ "Windows", "Spellbook", "Spellbook", "INV_Misc_Book_09", button = "SpellbookMicroButton" },
	{ "Windows", "Talents", "Talents", "Ability_Marksmanship", button = "TalentMicroButton" },
	{ "Windows", "Professions", "Professions", "Trade_Engineering", button = "ProfessionMicroButton" },
	{ "Windows", "QuestLog", "Map & Quest Log", "INV_Misc_Map_01", button = "QuestLogMicroButton" },
	{ "Windows", "GroupFinder", "Group finder", "INV_Misc_GroupNeedMore", button = "LFDMicroButton" },
	{ "Windows", "Collections", "Collections", "Ability_Mount_RidingHorse", button = "CollectionsMicroButton" },
	{ "Windows", "Guild", "Guild & Communities", "INV_Shirt_GuildTabard_01", button = "GuildMicroButton" },
	{ "Windows", "Journal", "Adventure guide", "INV_Misc_Book_11", button = "EJMicroButton" },
	{ "Windows", "Calendar", "Calendar", "INV_Misc_Note_01", button = "GameTimeFrame" },
	{ "Windows", "Shop", "Shop", "INV_Misc_Coin_01", button = "StoreMicroButton" },
	{ "Windows", "GameMenu", "Game menu", "INV_Misc_Gear_01", button = "MainMenuMicroButton" },

	{ "Misc", "Dismount", "Dismount", "Ability_Mount_RidingHorse", text = "/dismount" },
	{ "Misc", "LeaveVehicle", "Leave vehicle", "Spell_ChargeNegative", text = "/leavevehicle" },
	{ "Misc", "Wave", "Wave", "Spell_Holy_Heal", text = "/wave" },
	{ "Misc", "Thank", "Thank", "Spell_Holy_Heal", text = "/thank" },
	{ "Misc", "Cheer", "Cheer", "Spell_Holy_Heal", text = "/cheer" },
	{ "Misc", "Dance", "Dance", "Spell_Holy_Heal", text = "/dance" },
	{ "Misc", "Bow", "Bow", "Spell_Holy_Heal", text = "/bow" },
	{ "Misc", "Hello", "Hello", "Spell_Holy_Heal", text = "/hello" },
	{ "Misc", "FPS", "Toggle FPS", "INV_Misc_PocketWatch_01", button = "ForeverGoToggleFPS" },
	{ "Misc", "SortBags", "Sort bags", "INV_Misc_Bag_10", button = "ForeverGoSortBags" },
	{ "Misc", "EatDrink", "Eat & drink", "INV_Misc_Food_15", button = "ForeverGoEatDrink", text = "/click ForeverGoEatDrink\n/click ForeverGoEatDrink2" },
	{ "Misc", "QuestItem", "Quest item", "INV_Misc_Bag_07", button = "ForeverGoQuestItem" },
	{ "Misc", "TrackQuest", "Track nearest quest", "INV_Misc_Map_01", button = "ForeverGoTrackQuest" },
	{ "Misc", "ReadyCheck", "Ready check", "INV_Misc_Note_01", text = "/readycheck" },
	{ "Misc", "Pull", "Pull countdown (5 s)", "INV_Misc_PocketWatch_02", text = "/countdown 5" },
	{ "Misc", "MinimapZoom", "Minimap zoom", "INV_Misc_Spyglass_03", button = "ForeverGoMinimapZoom" },
}
for i = 0, 8 do
	CATALOG[#CATALOG + 1] = { "Targeting", i == 0 and "MarkClear" or "Mark" .. i, i == 0 and "Clear raid marker" or "Raid marker " .. i, "INV_Misc_Gem_Variety_01", text = "/tm " .. i }
end

local api = {}
ns.GoActions = api
api.CATALOG, api.PREFIX = CATALOG, PREFIX

function api.MacroName(short) return (PREFIX .. short):sub(1, 16) end

-- CreateMacro takes a file ID or a bare icon name, not a texture path: the path's file ID, else the name after Icons\.
local function macroIcon(icon)
	if type(icon) ~= "string" then return icon end

	local id = GetFileIDFromPath and GetFileIDFromPath(icon)
	return id or (icon:gsub("^[Ii]nterface\\[Ii]cons\\", ""))
end

-- Creates or refreshes the macro behind an entry: a character macro, or an account one when the character slots are full
-- (the FG: prefix keeps either out of the book's Macros tab). Out of combat only; nil when both are full, with the engine's
-- reason in chat.
function api.EnsureMacro(entry, icon)
	if InCombatLockdown() or not (GetMacroIndexByName and CreateMacro) then return nil end

	local name, body, tex = api.MacroName(entry[1]), entry[3], macroIcon(icon)
	local index = GetMacroIndexByName(name)
	if index and index > 0 then
		if EditMacro then pcall(EditMacro, index, name, tex, body) end
		return name
	end

	local ok, made = pcall(CreateMacro, name, tex, body, true)
	if not (ok and made) then ok, made = pcall(CreateMacro, name, tex, body, false) end
	if ok and made then return name end

	ns.Print("No free character macro slot for " .. entry[2] .. "." .. (ok and "" or " (" .. tostring(made) .. ")"))
	return nil
end

function api.Pickup(entry, icon)
	local name = api.EnsureMacro(entry, icon)
	if name and PickupMacro then PickupMacro(name) end

	return name
end

-- The macro body: its text, else a /click of its button while that button exists (nil: not offered).
local function bodyOf(row)
	if row.text then return row.text end

	local name = row.button
	return name and _G[name] and CLICK[row.press or "up"]:format(name, name)
end

-- Every offered entry flattened for a list: { name = label, icon = file path, entry = { short, label, body }, group }.
function api.List()
	local list = {}
	for _, row in ipairs(CATALOG) do
		local body = bodyOf(row)
		if body then list[#list + 1] = { name = row[3], icon = ICONS .. row[4], entry = { row[2], row[3], body }, group = row[1] } end
	end

	return list
end

-- Our buttons --------------------------------------------------------------------------------------------------------------
-- Ported from FCT (TweaksActions.lua, TweaksGear.lua), renamed ForeverGo*. Plain buttons touch nothing protected; the secure
-- ones get their attributes out of combat only.

local T = {
	NO_HEAL = "Best healing potion: no healing potion in your bags for your level.",
	NO_MANA = "Best mana potion: no mana potion in your bags for your level.",
	NO_GRENADE = "Best grenade: no grenade in your bags for your level.",
	NO_BANDAGE = "Best bandage: no bandage in your bags for your level.",
	NO_FOOD = "Eat & drink: no food or drink in your bags.", NO_QUEST_ITEM = "Quest item: none of your quests has an item to use.",
	NO_QUEST = "Track nearest quest: no quest with a place on the map.", TRACKING = "Tracking: %s",
}
api.T = T

local function call(fn, ...)
	if not fn then return end

	local ok, a, b, c, d, e, f, g = pcall(fn, ...)
	if ok then return a, b, c, d, e, f, g end
end
local function secret(v) return issecretvalue ~= nil and issecretvalue(v) end
local function shown(v)
	if secret(v) or type(v) ~= "string" or v == "" then return nil end
	return v
end
local function plain(name, onClick)
	local button = CreateFrame("Button", name, UIParent)
	button:RegisterForClicks("AnyUp")
	button:SetScript("OnClick", onClick)
	return button
end

-- Toggle FPS (a display only) and Sort bags.
plain("ForeverGoToggleFPS", function()
	if FramerateFrame and FramerateFrame.Toggle then return FramerateFrame:Toggle() end
	if ToggleFramerate then ToggleFramerate() end
end)
plain("ForeverGoSortBags", function()
	if InCombatLockdown() or not (C_Container and C_Container.SortBags) then return end
	if PlaySound and SOUNDKIT and SOUNDKIT.UI_BAG_SORTING_01 then PlaySound(SOUNDKIT.UI_BAG_SORTING_01) end
	C_Container.SortBags()
end)

-- Track nearest quest: the nearest by distance, again for the next nearest.
local function nearest()
	local Q, list = C_QuestLog, {}
	if not Q then return list end

	for i = 1, call(Q.GetNumQuestLogEntries) or 0 do
		local info = call(Q.GetInfo, i)
		local distance = info and not info.isHeader and info.questID and call(Q.GetDistanceSqToQuest, info.questID)
		if distance and not secret(distance) then list[#list + 1] = { id = info.questID, title = info.title, distance = distance } end
	end
	table.sort(list, function(a, b) return a.distance < b.distance end)
	return list
end
api.Nearest = nearest
plain("ForeverGoTrackQuest", function()
	local list = nearest()
	if not (list[1] and C_SuperTrack and C_SuperTrack.SetSuperTrackedQuestID) then return ns.Print(T.NO_QUEST) end

	local current, pick = call(C_SuperTrack.GetSuperTrackedQuestID), list[1]
	for i, quest in ipairs(list) do
		if quest.id == current then pick = list[i % #list + 1] end
	end
	C_SuperTrack.SetSuperTrackedQuestID(pick.id)
	ns.Print(T.TRACKING:format(tostring(pick.title)))
end)

-- A secure button the macro's /click (a release) presses: it acts on the release whatever ActionButtonUseKeyDown says.
local function secureButton(name, kind)
	local button = CreateFrame("Button", name, UIParent, "SecureActionButtonTemplate")
	button:SetAttribute("type", kind)
	button:SetAttribute("useOnKeyDown", false)
	button:RegisterForClicks("AnyUp", "AnyDown")
	return button
end

-- Mark next: the snippet steps the mark on each release before the button sets it, skull down to star, then 0 (cleared);
-- in combat too. Back to skull after combat and when the group changes.
local MARK_SNIPPET = [[
	if down then return end
	local i = self:GetAttribute("fg-next") or 1
	self:SetAttribute("marker", (9 - i) % 9)
	self:SetAttribute("fg-next", i % 9 + 1)
]]
local mark = secureButton("ForeverGoMarkNext", "raidtarget")
mark:SetAttribute("action", "set")
mark:SetAttribute("unit", "target")
mark:SetAttribute("fg-next", 1)
mark:SetAttribute("marker", 8)
CreateFrame("Frame", nil, UIParent, "SecureHandlerBaseTemplate"):WrapScript(mark, "OnClick", MARK_SNIPPET)
local function markFromSkull() if not InCombatLockdown() then mark:SetAttribute("fg-next", 1) end end
ns.Listen("PLAYER_REGEN_ENABLED", markFromSkull)
ns.Listen("GROUP_ROSTER_UPDATE", markFromSkull)

-- Minimap zoom: the minimap's own zoom-in button until fully in, then zoom-out, and back (read out of combat).
local zoom = secureButton("ForeverGoMinimapZoom", "click")
local zoomingIn = true
zoom:SetScript("PreClick", function(self, _, down)
	if down or InCombatLockdown() or not (Minimap and Minimap.ZoomIn and Minimap.ZoomOut) then return end

	local level, levels = call(Minimap.GetZoom, Minimap), call(Minimap.GetZoomLevels, Minimap)
	if level and levels then
		if level >= levels - 1 then zoomingIn = false elseif level <= 0 then zoomingIn = true end
	end
	self:SetAttribute("clickbutton", zoomingIn and Minimap.ZoomIn or Minimap.ZoomOut)
end)
ns.Listen("PLAYER_ENTERING_WORLD", function()
	if not InCombatLockdown() and Minimap and Minimap.ZoomIn and not zoom:GetAttribute("clickbutton") then zoom:SetAttribute("clickbutton", Minimap.ZoomIn) end
end)

-- Best items: secure item buttons holding the best bag item of each kind, written out of combat (usable in combat with
-- what was written before it). Best: the highest required level the character meets, then the higher item level.
-- A potion or food kind is which pool the use spell restores (aura stats, else the description's HEALTH / MANA words).
-- A grenade is a harmful item in an explosive subclass. Names are never read: they are localised.
local ITEM_CLASS = Enum and Enum.ItemClass or {}
local SUB = Enum and Enum.ItemConsumableSubclass or {}
local CONSUMABLE, TRADE_GOODS = ITEM_CLASS.Consumable or 0, ITEM_CLASS.Tradegoods or 7
local POTION, BANDAGE, FOOD_DRINK = SUB.Potion or 1, SUB.Bandage or 7, SUB.Fooddrink or 5
local MANA = Enum and Enum.PowerType and Enum.PowerType.Mana or 0
local EXPLOSIVE = { [CONSUMABLE] = { [SUB.Generic or 0] = true, [SUB.Device or 14] = true }, [TRADE_GOODS] = { [2] = true } }

local function nudge(spellID)
	local fn = C_Spell and C_Spell.IsSpellDataCached
	if not (spellID and fn) then return end

	local ready = call(fn, spellID)
	if secret(ready) or ready ~= false then return end

	call(C_Spell.RequestLoadSpellData, spellID)
end

-- ponytail: a direct heal or energize reports no aura, so the description is matched to the client's HEALTH and MANA.
-- A locale that inflects those words ("здоровья" vs "Здоровье") misses until the aura reports the pool.
local function described(spellID)
	local get = C_Spell and C_Spell.GetSpellDescription
	local text = get and call(get, spellID)
	text = shown(text)
	if not text then return false, false end

	text = text:lower()
	local health, mana = shown(_G.HEALTH), shown(_G.MANA)
	local heals = health and text:find(health:lower(), 1, true) ~= nil
	local restores = mana and text:find(mana:lower(), 1, true) ~= nil
	return heals == true, restores == true
end

local function pools(spellID)
	if not spellID then return false, false end

	nudge(spellID)
	local health, powers
	local get = C_Spell and C_Spell.GetAuraStatChanges
	if get then health, powers = call(get, spellID) end

	local heal = type(health) == "number" and not secret(health) and health > 0
	local mana = false
	if type(powers) == "table" and not secret(powers) then
		for _, change in ipairs(powers) do
			local powerType, amount
			if not secret(change) then powerType, amount = change.powerType, change.amount end
			if not secret(powerType) and not secret(amount) and powerType == MANA and type(amount) == "number" and amount > 0 then mana = true end
		end
	end
	if heal or mana then return heal == true, mana end

	return described(spellID)
end

local function harmful(id, spellID)
	local itemFn = C_Item and C_Item.IsHarmfulItem
	if itemFn and id then
		local flag = call(itemFn, id)
		if not secret(flag) and flag ~= nil then return flag == true end
	end
	local spellFn = C_Spell and C_Spell.IsSpellHarmful
	if not (spellFn and spellID) then return false end

	local flag = call(spellFn, spellID)
	return not secret(flag) and flag == true
end

local function ofSubclass(item, sub) return item.classID == CONSUMABLE and item.subClassID == sub end
local KINDS = {
	heal = function(item) return ofSubclass(item, POTION) and item.heal end,
	mana = function(item) return ofSubclass(item, POTION) and item.mana end,
	food = function(item) return ofSubclass(item, FOOD_DRINK) and item.heal end,
	drink = function(item) return ofSubclass(item, FOOD_DRINK) and item.mana end,
	bandage = function(item) return ofSubclass(item, BANDAGE) end,
	grenade = function(item)
		local filed = EXPLOSIVE[item.classID]
		return filed and filed[item.subClassID] and item.harm or false
	end,
}
api.KINDS = KINDS

-- The best bag item of each kind: { kind = { id, min, ilvl } }. An item not loaded yet (no name) is asked for; its arrival
-- rescans (GET_ITEM_INFO_RECEIVED).
local loading = {}
function api.Best()
	local best, level = {}, call(UnitLevel, "player") or 0
	loading = {}
	for bag = 0, NUM_BAG_SLOTS or 4 do
		for slot = 1, call(C_Container.GetContainerNumSlots, bag) or 0 do
			local info = call(C_Container.GetContainerItemInfo, bag, slot)
			local id = info and info.itemID
			local _, _, _, _, _, classID, subClassID = call(C_Item.GetItemInfoInstant, id)
			local name, _, _, ilvl, minLevel = call(C_Item.GetItemInfo, id)
			local _, spellID = call(C_Item.GetItemSpell, id)
			if secret(spellID) then spellID = nil end
			if id and not secret(name) and name == nil then
				loading[id] = true
				call(C_Item.RequestLoadItemDataByID, id)
			end
			local heal, mana = pools(spellID)
			local item = { id = id, classID = classID, subClassID = subClassID, heal = heal, mana = mana, harm = harmful(id, spellID) }
			minLevel, ilvl = minLevel or 0, ilvl or 0
			for kind, fits in pairs(KINDS) do
				local held = best[kind]
				if id and fits(item) and minLevel <= level and (not held or minLevel > held.min or minLevel == held.min and ilvl > held.ilvl) then
					best[kind] = { id = id, min = minLevel, ilvl = ilvl }
				end
			end
		end
	end

	return best
end

-- button.item: "item:<id>", "" for none. Written only out of combat and only when it changes.
local function setItem(button, id)
	local item = id and "item:" .. id or ""
	if InCombatLockdown() or button.item == item then return end

	button.item = item
	button:SetAttribute("item", id and item or nil)
end

local items = {
	heal = secureButton("ForeverGoHealPotion", "item"), mana = secureButton("ForeverGoManaPotion", "item"),
	grenade = secureButton("ForeverGoGrenade", "item"), bandage = secureButton("ForeverGoBandage", "item"),
}
local eat, drink = secureButton("ForeverGoEatDrink", "item"), secureButton("ForeverGoEatDrink2", "item")
local questItem = secureButton("ForeverGoQuestItem", "item")
api.items, api.eat, api.drink, api.questItem = items, eat, drink, questItem
-- A bandage goes on a friendly target, else on yourself.
if RegisterAttributeDriver then RegisterAttributeDriver(items.bandage, "unit", "[help]target;player") end

local function usesMana()
	local kind = call(UnitPowerType, "player")
	return not secret(kind) and kind == MANA or select(2, UnitClass("player")) == "DRUID"
end

function api.RefreshItems()
	local best = api.Best()
	for kind, button in pairs(items) do setItem(button, best[kind] and best[kind].id) end
	local food, water = best.food, best.drink
	setItem(eat, food and food.id)
	setItem(drink, water and usesMana() and not (food and food.id == water.id) and water.id or nil)
end

-- Quest item: the super-tracked quest's item, else the nearest quest's that has one.
local function itemOf(logIndex)
	local link = logIndex and call(GetQuestLogSpecialItemInfo, logIndex)
	return type(link) == "string" and not secret(link) and tonumber(link:match("item:(%d+)")) or nil
end

function api.QuestItemID()
	local Q = C_QuestLog
	if not Q then return nil end

	local tracked = C_SuperTrack and call(C_SuperTrack.GetSuperTrackedQuestID)
	local id = tracked and itemOf(call(Q.GetLogIndexForQuestID, tracked))
	if id then return id end

	local best, bestDistance
	for i = 1, call(Q.GetNumQuestLogEntries) or 0 do
		local info = call(Q.GetInfo, i)
		local item = info and not info.isHeader and itemOf(i)
		if item then
			local distance = call(Q.GetDistanceSqToQuest, info.questID) or math.huge
			if secret(distance) then distance = math.huge end
			if not bestDistance or distance < bestDistance then best, bestDistance = item, distance end
		end
	end

	return best
end

function api.RefreshQuestItem() setItem(questItem, api.QuestItemID()) end

-- A press out of combat rescans first (the PreClick runs before the item is used), then says so when there is none.
local NONE = { heal = T.NO_HEAL, mana = T.NO_MANA, grenade = T.NO_GRENADE, bandage = T.NO_BANDAGE }
for kind, button in pairs(items) do
	button:SetScript("PreClick", function(self, _, down)
		if down or InCombatLockdown() then return end

		api.RefreshItems()
		if self.item == "" then ns.Print(NONE[kind]) end
	end)
end
eat:SetScript("PreClick", function(_, _, down)
	if down or InCombatLockdown() then return end

	api.RefreshItems()
	if eat.item == "" and drink.item == "" then ns.Print(T.NO_FOOD) end
end)
questItem:SetScript("PreClick", function(self, _, down)
	if down or InCombatLockdown() then return end

	api.RefreshQuestItem()
	if self.item == "" then ns.Print(T.NO_QUEST_ITEM) end
end)

-- Bags are scanned only while one of these actions has its macro (it was placed somewhere); a burst of events runs once,
-- on the next frame, and a change in combat waits for its end.
local CONSUMABLES = { "HealPotion", "ManaPotion", "Bandage", "Grenade", "EatDrink" }
local function consumablePlaced()
	if not GetMacroIndexByName then return false end

	for _, short in ipairs(CONSUMABLES) do
		if (GetMacroIndexByName(api.MacroName(short)) or 0) > 0 then return true end
	end
	return false
end

local dirty, queued = {}, false
function api.Flush()
	queued = false
	if InCombatLockdown() then return end

	if dirty.bags and consumablePlaced() then api.RefreshItems() end
	if dirty.quest and (GetMacroIndexByName and (GetMacroIndexByName(api.MacroName("QuestItem")) or 0) > 0) then api.RefreshQuestItem() end
	dirty = {}
end

local function dirtier(part)
	return function()
		dirty[part] = true
		if queued or InCombatLockdown() or not (C_Timer and C_Timer.After) then return end

		queued = true
		C_Timer.After(0, api.Flush)
	end
end
local bagsDirty, questDirty = dirtier("bags"), dirtier("quest")
ns.Listen("GET_ITEM_INFO_RECEIVED", function(id, ok) if ok ~= false and loading[id] then loading = {} bagsDirty() end end)
ns.Listen("PLAYER_REGEN_ENABLED", api.Flush)
for _, event in ipairs({ "BAG_UPDATE_DELAYED", "PLAYER_LEVEL_UP", "PLAYER_ENTERING_WORLD", "UPDATE_MACROS" }) do ns.Listen(event, bagsDirty) end
for _, event in ipairs({ "QUEST_LOG_UPDATE", "SUPER_TRACKING_CHANGED", "BAG_UPDATE_DELAYED", "ZONE_CHANGED_NEW_AREA", "PLAYER_ENTERING_WORLD", "UPDATE_MACROS" }) do ns.Listen(event, questDirty) end

-- The wheel opens whole while the Spellbook shows (Wheel.lua syncGrid listens for this edge).
local lastBook
local poller = CreateFrame("Frame")
local elapsed = 0
poller:SetScript("OnUpdate", function(_, dt)
	elapsed = elapsed + dt
	if elapsed < POLL then return end

	elapsed = 0
	local book = ns.Session() and ns.Spellbook and ns.Spellbook() or nil
	if (book ~= nil) ~= (lastBook ~= nil) then ns.Fire("FWT_SPELLBOOK", book ~= nil) end
	lastBook = book
end)
