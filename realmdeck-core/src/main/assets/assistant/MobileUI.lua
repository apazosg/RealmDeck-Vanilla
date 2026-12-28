local M = RealmDeckMobile or {}
RealmDeckMobile = M

-- Use Octo's own header and per-character placement, including existing installs.
local function AttachQuestGrip()
  local tracker = QuestieOcto and QuestieOcto.TrackerFrame
  if not tracker or not tracker.header or not tracker.minimize or tracker.realmDeckGrip then return end
  local frame = tracker.frame
  if not frame or not tracker.SaveGeometry or not tracker.ApplyLockState then return end

  local grip = CreateFrame("Button", nil, tracker.header)
  tracker.realmDeckGrip = grip
  grip:SetPoint("LEFT", tracker.header, "LEFT", 0, 0)
  grip:SetPoint("RIGHT", tracker.minimize, "LEFT", -8, 0)
  grip:SetHeight(26)
  local background = grip:CreateTexture(nil, "BACKGROUND")
  background:SetAllPoints(grip)
  background:SetTexture(0.04, 0.03, 0.02, 0.8)
  tracker.minimize:SetWidth(28)
  tracker.minimize:SetHeight(26)
  local label = grip:CreateFontString(nil, "OVERLAY", "GameFontNormal")
  label:SetAllPoints(grip)
  label:SetText(QUESTS_LABEL or QUESTS or "Quests")
  if frame.SetClampedToScreen then frame:SetClampedToScreen(true) end

  -- The editor overlay owns placement, even when Octo is unlocked.
  tracker.header:SetScript("OnMouseDown", nil)
  tracker.header:SetScript("OnMouseUp", nil)
  local function scrollButton(direction, anchor, delta)
    local button = CreateFrame("Button", nil, grip)
    button:SetWidth(32)
    button:SetHeight(28)
    button:SetPoint(anchor, grip, anchor, 0, 0)
    button:SetNormalTexture("Interface\\ChatFrame\\UI-ChatIcon-Scroll"..direction.."-Up")
    button:SetPushedTexture("Interface\\ChatFrame\\UI-ChatIcon-Scroll"..direction.."-Down")
    button:SetScript("OnClick", function() tracker:ScrollBy(delta) end)
    button:Hide()
    return button
  end
  local up = scrollButton("Up", "LEFT", 1)
  local down = scrollButton("Down", "RIGHT", -1)
  local layout = tracker.LayoutVisibleRows
  tracker.LayoutVisibleRows = function(self)
    layout(self)
    local first, last = self:GetVisibleRowRange()
    if first > 1 then up:Show() else up:Hide() end
    if last < self.rowCount then down:Show() else down:Hide() end
  end
  tracker.scroll:SetScript("OnHide", function() up:Hide(); down:Hide() end)
  local saved = QuestieOctoDB and QuestieOctoDB.tracker
  local window = saved and saved.window
  -- Move only Octo's stock anchor.
  if window and math.abs((tonumber(window.x) or -30) + 30) < 1 and
      math.abs((tonumber(window.y) or -180) + 180) < 1 then
    frame:ClearAllPoints()
    frame:SetPoint("TOPLEFT", UIParent, "TOPLEFT", 12, -UIParent:GetHeight() * 0.13)
  end
  if saved and saved.expanded == false then tracker:ToggleExpanded() end
end

local function AttachQuestActions()
  local octo = QuestieOcto
  local tracker = octo and octo.TrackerFrame
  if not tracker or not tracker.AddRow or tracker.realmDeckActions then return end
  local menu, driver = octo.QuestMenu, octo.TrackerDriver
  if not menu or not driver then return end
  tracker.realmDeckActions = true
  local spanish = string.sub(GetLocale(), 1, 2) == "es"
  local function L(es, en) return spanish and es or en end

  local panel = CreateFrame("Frame", nil, UIParent)
  panel:Hide()
  panel:SetFrameStrata("DIALOG")
  panel:SetPoint("CENTER", UIParent, "CENTER", 0, 0)
  panel:SetWidth(324)
  panel:EnableMouse(true)
  panel:SetBackdrop({bgFile="Interface\\ChatFrame\\ChatFrameBackground",
    edgeFile="Interface\\Tooltips\\UI-Tooltip-Border", edgeSize=14})
  panel:SetBackdropColor(0.04, 0.04, 0.04, 0.96)
  local title = panel:CreateFontString(nil, "OVERLAY", "GameFontNormalLarge")
  title:SetPoint("TOP", panel, "TOP", 0, -10)
  title:SetWidth(298)
  title:SetHeight(40)
  local buttons = {}
  local function active(id)
    return octo.QuestLog and octo.QuestLog.active and octo.QuestLog.active[id]
  end

  local function show(id, objective)
    local state = active(id)
    if not state then return end
    if GameTooltip then GameTooltip:Hide() end
    title:SetText(objective and (objective.rawText or objective.text) or state.title)
    local count = 0
    local function action(text, run)
      count = count + 1
      local button = buttons[count]
      if not button then
        button = CreateFrame("Button", nil, panel, "UIPanelButtonTemplate")
        buttons[count] = button
        button:SetPoint("TOP", panel, "TOP", 0, -52 - (count-1)*42)
        button:SetWidth(300)
        button:SetHeight(38)
      end
      button:SetText(text)
      button:SetScript("OnClick", function()
        panel:Hide()
        if run and active(id) then run() end
      end)
      button:Show()
    end
    if objective then
      local index = tonumber(objective.index)
      action(menu:IsFocused(id, index) and L("Quitar prioridad", "Remove focus") or L("Priorizar objetivo", "Focus objective"),
        function() menu:ToggleFocus(id, index) end)
      action(menu:IsObjectiveHidden(id, index) and L("Mostrar iconos", "Show icons") or L("Ocultar iconos", "Hide icons"),
        function() menu:ToggleObjectiveHidden(id, index) end)
      action(L("Volver", "Back"), function() show(id) end)
    else
      action(L("Ver detalles", "View details"), function() tracker:OpenQuest(id) end)
      action(L("Dejar de seguir", "Stop tracking"), function() driver:Untrack(id) end)
      if not state.complete then
        action(menu:IsQuestHidden(id) and L("Mostrar iconos", "Show icons") or L("Ocultar iconos", "Hide icons"),
          function() menu:ToggleQuestHidden(id) end)
        local objectives = state.objectives or {}
        for i = 1, table.getn(objectives) do
          local obj = objectives[i]
          if tonumber(obj.index) and not obj.complete then
            action((obj.rawText or obj.text or tostring(i)) .. "  >", function() show(id, obj) end)
          end
        end
      end
      action(L("Enlazar en el chat", "Link in chat"), function()
        local quest = octo.QuestModel and octo.QuestModel:Get(id) or state
        local link = "|cffffff00|Hquest:"..id..":"..(quest.level or state.level or 0).."|h["..(quest.title or state.title).."]|h|r"
        local edit = ChatFrame1EditBox or ChatFrameEditBox
        if edit and edit:IsVisible() then
          edit:SetText((edit:GetText() or "") .. link)
          edit:SetFocus()
        else
          ChatFrame_OpenChat(link)
        end
      end)
      action("|cffff6666" .. L("Abandonar misión", "Abandon quest") .. "|r", function()
        local quest = active(id)
        local index = quest.logIndex
        if not index or GetQuestLogTitle(index) ~= quest.title then return end
        SelectQuestLogEntry(index)
        if GetQuestLogSelection() ~= index then return end
        -- Use Vanilla's own confirmation, including the quest item warning.
        if QuestLogFrameAbandonButton then
          QuestLogFrameAbandonButton:Click()
        else
          SetAbandonQuest()
          StaticPopup_Show("ABANDON_QUEST", GetAbandonQuestName())
        end
      end)
    end
    action(L("Cerrar", "Close"))
    for i = count+1, table.getn(buttons) do buttons[i]:Hide() end
    panel:SetHeight(60 + count*42)
    panel:Show()
  end

  -- Octo reuses the same buttons for zone headings, quests and objectives.
  local function attach(row)
    if row.realmDeckPress then return end
    local click, down = row:GetScript("OnClick"), row:GetScript("OnMouseDown")
    if not click then return end
    row.realmDeckPress = true
    local start, id, x, y
    row:SetScript("OnMouseDown", function()
      if down then down() end
      start = nil
      if arg1 == "LeftButton" and row.kind == "quest" then
        start, id = GetTime(), row.questID
        x, y = GetCursorPosition()
      end
    end)
    row:SetScript("OnClick", function()
      local pressed = start
      start = nil
      if pressed and arg1 == "LeftButton" then
        local u, v = GetCursorPosition()
        if row.kind ~= "quest" or id ~= row.questID or (u-x)^2 + (v-y)^2 > 18*18 then return end
        if not IsControlKeyDown() and not IsShiftKeyDown() and active(id) then
          show(id)
          return
        end
      end
      click()
    end)
  end
  -- Style after Octo's text pass, before it measures the visible page.
  local measure = tracker.ApplyVisibleRowsHeight
  tracker.ApplyVisibleRowsHeight = function(self)
    self.maxHeight = UIParent:GetHeight() * 0.48 * UIParent:GetEffectiveScale() / self.frame:GetEffectiveScale()
    for i = 1, self.rowCount do
      local row = self.rows[i]
      if row.kind == "quest" then
        if not row.realmDeckBar then
          local bar = row:CreateTexture(nil, "BACKGROUND")
          bar:SetPoint("TOPLEFT", row, "TOPLEFT", 0, -1)
          bar:SetPoint("BOTTOMRIGHT", row, "BOTTOMRIGHT", 0, 2)
          bar:SetTexture(0.13, 0.08, 0.03, 0.9)
          row.realmDeckBar = bar
          local arrow = row:CreateFontString(nil, "OVERLAY", "GameFontNormalLarge")
          arrow:SetPoint("RIGHT", row, "RIGHT", -6, 0)
          arrow:SetText(">")
          row.realmDeckArrow = arrow
        end
        row.realmDeckBar:Show()
        row.realmDeckArrow:Show()
        row:SetHeight(math.max(32, row:GetHeight()))
        row.text:ClearAllPoints()
        row.text:SetPoint("LEFT", row, "LEFT", 6, 0)
        row.text:SetPoint("RIGHT", row, "RIGHT", -24, 0)
      elseif row.realmDeckBar then
        row.realmDeckBar:Hide()
        row.realmDeckArrow:Hide()
      end
    end
    return measure(self)
  end
  for i = 1, table.getn(tracker.rows) do attach(tracker.rows[i]) end
  local add = tracker.AddRow
  tracker.AddRow = function(self, text, kind, id, complete, level, failed)
    local row = add(self, text, kind, id, complete, level, failed)
    attach(row)
    return row
  end
  tracker:Render()
end

local questInit = CreateFrame("Frame")
function questInit:AttachAfterStart()
  -- Octo builds its tracker during FOUNDATION_READY, after world entry.
  questInit:SetScript("OnUpdate", function()
    questInit:SetScript("OnUpdate", nil)
    AttachQuestGrip()
    AttachQuestActions()
    if M.InitQuestLayout and QuestieOcto.TrackerFrame then
      M.InitQuestLayout(QuestieOcto.TrackerFrame.frame)
    end
  end)
end
questInit:RegisterEvent("PLAYER_ENTERING_WORLD")
questInit:SetScript("OnEvent", function()
  questInit:UnregisterEvent("PLAYER_ENTERING_WORLD")
  if not QuestieOcto then return end
  if QuestieOcto.ready then
    questInit:AttachAfterStart()
  else
    QuestieOcto:RegisterMessage("FOUNDATION_READY", questInit, "AttachAfterStart")
  end
end)

local nativePanels = {
  "CharacterFrame", "SpellBookFrame", "PlayerSpellsFrame", "TalentFrame", "PlayerTalentFrame",
  "WorldMapFrame", "QuestLogFrame", "QuestFrame", "GossipFrame", "TaxiFrame",
  "AuctionFrame", "AuctionHouseFrame", "BankFrame", "GuildBankFrame", "MailFrame", "TradeFrame",
  "MerchantFrame", "LootFrame", "ClassTrainerFrame", "TradeSkillFrame", "CraftFrame", "ProfessionsFrame",
  "FriendsFrame", "GuildFrame", "GameMenuFrame",
}

function M.Panel(nativeOnly)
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
