local M = RealmDeckMobile or {}
RealmDeckMobile = M

local function touchAPI()
  local ns = ForeverGoUI
  if ns and ns.app and ns.Wheel and ns.Book and ns.Hub then return ns end
end

function M.Panel()
  local ns = touchAPI()
  local open, bags, right = false, false, 0
  local width = UIParent:GetWidth()
  local function include(frame)
    if frame and frame.IsShown and frame:IsShown() then
      open = true
      local edge = frame.GetRight and frame:GetRight()
      if edge and width > 0 then right = math.max(right, edge / width) end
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

  for _, name in ipairs({ "CharacterFrame", "WorldMapFrame", "QuestLogFrame", "PlayerSpellsFrame", "SpellBookFrame", "FriendsFrame", "MerchantFrame", "GossipFrame", "MailFrame", "TradeFrame" }) do
    include(_G[name])
  end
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
