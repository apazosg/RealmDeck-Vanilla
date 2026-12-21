local ns = ForeverGoUI
if not (ns and ns.app) then return end

-- Double-tap on an item button opens Blizzard's own context menu (MenuUtil.CreateContextMenu) with the actions that
-- need Shift/Ctrl on a PC. Tap and hold stay untouched: we only post-hook the buttons' Blizzard click handlers, we
-- never replace a script and never call a protected function ("use", "equip" and "sell" stay on hold = right click).
-- Gated on ns.On("itemMenu"). The menu sits at the dock top-left, and GameTooltip stays hidden while it is open.
local DOUBLE_TAP = 0.35
-- Menu rows are 20 units tall (MenuVariants.CreateFontString). TARGET_DP of a PHONE_DP-tall landscape screen is the
-- finger-sized row; the menu is scaled up to that, but never so far that all rows no longer fit the screen height.
local ROW, PHONE_DP, TARGET_DP, FIT, MAX_SCALE = 20, 411, 48, 0.85, 2.6
local HINT = "Hold the item to use, equip or sell"

local ItemMenu = {}
ns.ItemMenu = ItemMenu

local lastButton, lastTime, openMenu, compareShown

local function nop() end

-- item = { link, count, locked, questID, pickup = fn }
local function entries(item)
	local list, link, questID = {}, item.link, item.questID
	local function add(text, fn) list[#list + 1] = { text = text, fn = fn } end

	add("Link in chat", function() if not ChatFrameUtil.InsertLink(link) then ChatFrameUtil.OpenChat(link) end end)
	add("Preview", function() DressUpItemLink(link) end)
	if (item.count or 0) > 1 and not item.locked and item.split then add("Split stack", item.split) end
	add("Compare", function()
		compareShown = true
		GameTooltip:SetOwner(item.owner, "ANCHOR_RIGHT")
		GameTooltip:SetHyperlink(link)
		GameTooltip_ShowCompareItem(GameTooltip)
	end)
	if questID then
		if C_QuestLog.GetQuestWatchType(questID) then add("Untrack quest", function() C_QuestLog.RemoveQuestWatch(questID) end)
		else add("Track quest", function() C_QuestLog.AddQuestWatch(questID) end) end
	end
	if item.pickup then add("Pick up", item.pickup) end
	add("Cancel", nop)

	return list
end
ItemMenu.entries = entries

local function scaleFor(rows)
	local height = UIParent:GetHeight()
	local wanted = height * TARGET_DP / PHONE_DP / ROW
	local fits = height * FIT / ((rows + 1) * ROW)

	return math.max(1, math.min(wanted, fits, MAX_SCALE))
end
ItemMenu.scaleFor = scaleFor

local function place(menu, factor)
	-- Anchored to the dock's top-left, in the menu's own units after scaling.
	local scale = UIParent:GetScale() * factor
	menu:SetScale(scale)
	local dock = ns.Dock()
	local effective = menu:GetEffectiveScale()
	local ui = UIParent:GetEffectiveScale()
	menu:ClearAllPoints()
	menu:SetPoint("TOPLEFT", UIParent, "TOPLEFT", (dock.left + 8) * ui / effective, -dock.topWide * ui / effective)
	menu:SetClampedToScreen(true)
end

local function hideTooltip()
	if not (openMenu and openMenu:IsShown()) then openMenu = nil return end
	if not compareShown then GameTooltip:Hide() end
end

function ItemMenu.Open(owner, item)
	local list = entries(item)
	local menu = MenuUtil.CreateContextMenu(owner, function(_, root)
		for i = 1, #list do
			local entry = list[i]
			root:CreateButton(entry.text, entry.fn)
		end
		root:CreateDivider()
		root:CreateButton(HINT, nop):SetEnabled(false)
	end)
	if menu then
		pcall(place, menu, scaleFor(#list + 1))
		openMenu, compareShown = menu, false
		GameTooltip:Hide()
	end

	return menu
end

local function describeContainer(button)
	local bag, slot = button:GetBagID(), button:GetID()
	local link = C_Container.GetContainerItemLink(bag, slot)
	if not link then return nil end

	local info = C_Container.GetContainerItemInfo(bag, slot) or {}
	local quest = C_Container.GetContainerItemQuestInfo and C_Container.GetContainerItemQuestInfo(bag, slot)

	return {
		link = link, owner = button, count = info.stackCount, locked = info.isLocked,
		questID = quest and quest.isQuestItem and quest.questID and quest.questID > 0 and quest.questID or nil,
		pickup = function() C_Container.PickupContainerItem(bag, slot) end,
		split = function() StackSplitFrame:OpenStackSplitFrame(info.stackCount, button, "BOTTOMRIGHT", "TOPRIGHT") end,
	}
end

local function describeBank(button)
	local tab, slot = button:GetBankTabID(), button:GetContainerSlotID()
	local link = C_Container.GetContainerItemLink(tab, slot)
	if not link then return nil end

	local info = C_Container.GetContainerItemInfo(tab, slot) or {}

	return {
		link = link, owner = button, count = info.stackCount, locked = info.isLocked,
		pickup = function() C_Container.PickupContainerItem(tab, slot) end,
		split = function() StackSplitFrame:OpenStackSplitFrame(info.stackCount, button, "BOTTOMLEFT", "TOPLEFT") end,
	}
end

local function describeSlot(button)
	local id = button:GetID()
	local link = GetInventoryItemLink("player", id)
	if not link then return nil end

	return { link = link, owner = button, pickup = function() PickupInventoryItem(id) end }
end

local function describeMerchant(button)
	local id = button:GetID()
	local buyback = MerchantFrame and MerchantFrame.selectedTab == 2
	local link = buyback and GetBuybackItemLink(id) or GetMerchantItemLink(id)
	if not link then return nil end

	return { link = link, owner = button }
end

-- Called after Blizzard's own click handler of a button. A left click twice on the same button within DOUBLE_TAP opens
-- the menu; a right click (hold) or a click on another button restarts the count.
function ItemMenu.OnClick(describe, button, mouse)
	if mouse and mouse ~= "LeftButton" then lastButton = nil return end

	local now = GetTime()
	local double = lastButton == button and now - lastTime <= DOUBLE_TAP
	lastButton, lastTime = button, now
	if not double or not ns.On("itemMenu") then return end

	lastButton = nil
	if CursorHasItem() then return end

	local ok, item = pcall(describe, button)
	if ok and item then ItemMenu.Open(button, item) end
end

local function hookClick(target, name, describe)
	hooksecurefunc(target, name, function(button, mouse) ItemMenu.OnClick(describe, button, mouse) end)
end

ns.Listen("FWT_READY", function()
	if not (MenuUtil and MenuUtil.CreateContextMenu) then return end

	-- A tooltip that shows while the menu is open (the item under the finger) would cover the rows. A post-hook on Show,
	-- not HookScript("OnShow"): an addon script handler in Blizzard's OnShow chain taints the handlers that run after it.
	if GameTooltip and GameTooltip.Show then hooksecurefunc(GameTooltip, "Show", hideTooltip) end

	-- These Blizzard handlers are global functions called by name from the XML scripts, so a post-hook sees every button.
	if ContainerFrameItemButton_OnClick then hookClick(_G, "ContainerFrameItemButton_OnClick", describeContainer) end
	if PaperDollItemSlotButton_OnClick then hookClick(_G, "PaperDollItemSlotButton_OnClick", describeSlot) end
	if MerchantItemButton_OnClick then hookClick(_G, "MerchantItemButton_OnClick", describeMerchant) end
	-- The bank button is a mixin method copied onto each button when it is created, so this covers buttons made later.
	if BankPanelItemButtonMixin then hookClick(BankPanelItemButtonMixin, "OnClick", describeBank) end
end)
