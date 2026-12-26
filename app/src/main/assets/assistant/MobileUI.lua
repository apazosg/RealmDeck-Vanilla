local M = RealmDeckMobile or {}
RealmDeckMobile = M

local function touchAPI()
  local ns = ForeverGoUI
  if ns and ns.app and ns.Wheel and ns.Book and ns.Hub then return ns end
end

local nativePanels = {
  "CharacterFrame", "SpellBookFrame", "PlayerSpellsFrame", "TalentFrame", "PlayerTalentFrame",
  "WorldMapFrame", "QuestLogFrame", "QuestFrame", "GossipFrame", "TaxiFrame",
  "AuctionFrame", "AuctionHouseFrame", "BankFrame", "GuildBankFrame", "MailFrame", "TradeFrame",
  "MerchantFrame", "LootFrame", "ClassTrainerFrame", "TradeSkillFrame", "CraftFrame", "ProfessionsFrame",
  "FriendsFrame", "GuildFrame", "GameMenuFrame",
}

function M.Panel(nativeOnly)
  local ns = touchAPI()
  local open, bags, right = false, false, 0
  local width = UIParent:GetWidth()
  local function include(frame)
    if frame and frame.IsVisible and frame:IsVisible() then
      open = true
      local edge = frame.GetRight and frame:GetRight()
      if edge and width > 0 then
        right = math.max(right, edge * frame:GetEffectiveScale() / (width * UIParent:GetEffectiveScale()))
      end
    end
  end

  if ns then
    include(_G.ForeverGoHub)
    if ns.Book.IsOpen() then
      open = true
      if width > 0 then right = math.max(right, ns.Book.Right() / width) end
    end
    local panelRight = ns.PanelRight()
    if panelRight ~= nil then
      open = true
      if width > 0 then right = math.max(right, panelRight / width) end
    end
  end

  for _, name in ipairs(nativePanels) do
    if _G then include(_G[name]) else include(getglobal(name)) end
  end
  if nativeOnly then return open, false, right end
  local manager = ContainerFrameSettingsManager
  local ok, frames = pcall(function() return manager and manager:GetBagsShown() end)
  if ok and type(frames) == "table" then
    for _, frame in ipairs(frames) do
      if frame and frame.IsShown and frame:IsShown() then bags = true end
    end
  elseif ok and type(frames) == "boolean" then
    bags = frames
  end
  if not bags then
    local combined = ContainerFrameCombinedBags
    bags = not not ((combined and combined.IsShown and combined:IsShown()) or (ContainerFrame1 and ContainerFrame1:IsShown()))
  end
  if bags then return true, true, 1 end
  return open, false, right
end
