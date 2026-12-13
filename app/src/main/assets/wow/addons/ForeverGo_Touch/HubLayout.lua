local ns = ForeverGoUI
if not (ns and ns.app) then return end

-- The hub's Layout page: global layout settings and the way into Edit Mode (EditMode.lua), which closes the hub and edits the
-- HUD on screen. Its Exit reopens this page. Blizzard's Edit Mode layouts are never written: "Reset whole layout" resets our
-- own places, the Blizzard frames' moves and the group scale (ns.HudReset).

local EM, Hub, Buttons = ns.EditMode, ns.Hub, ns.Buttons
if not (EM and Hub) then return end

-- dp: min, max, step.
local QUICK_SLOT, QUICK_GAP = { 26, 44, 1 }, { 2, 20, 1 }
local RESET_TEXT = "Reset every touch button to its default place, size and visibility?"
local EDIT_HINT = "Move, scale or hide any touch button. Tap one on screen to change just that one."

-- Blizzard's own Edit Mode (unit frames, minimap and the rest) through a secure /editmode macro, so opening it taints nothing.
-- It acts on release only (Buttons.lua onRelease), and not at the end of a swipe that scrolled the page.
local function blizzardButton(ui, scroll)
	if not EditModeManagerFrame then return end

	local row = ui.Button("Blizzard Edit Mode", function() end)
	row.button:Hide()
	local b = CreateFrame("Button", nil, row, "SecureActionButtonTemplate,UIPanelButtonTemplate")
	b:SetAllPoints()
	b:SetText("Blizzard Edit Mode")
	b:RegisterForClicks("LeftButtonUp")
	b:SetAttribute("useOnKeyDown", false)
	b:SetAttribute("macrotext", "/editmode")
	b:SetScript("OnMouseDown", function() b.from = scroll:GetVerticalScroll() end)
	b:SetScript("PreClick", function() b:SetAttribute("type", b.from == scroll:GetVerticalScroll() and "macro" or nil) end)
	b:SetScript("PostClick", function() if b:GetAttribute("type") then Hub.Close() end end)
end

local function build(page, ui)
	ui.Section("Edit the HUD")
	ui.Button("Edit Mode", function() EM.Enter() end)
	ui.Info("", nil, { desc = EDIT_HINT })

	ui.Section("Global")
	if Buttons and Buttons.QuickGrid then
		ui.Stepper("quickSlot", "Quick button size", {
			min = QUICK_SLOT[1], max = QUICK_SLOT[2], step = QUICK_SLOT[3], unit = " dp", parent = "quickButtons",
			get = function() return Buttons.QuickGrid().slot end, set = function(v) Buttons.SetQuickGrid("slot", v) end,
		})
		ui.Stepper("quickGap", "Quick button gap", {
			min = QUICK_GAP[1], max = QUICK_GAP[2], step = QUICK_GAP[3], unit = " dp", parent = "quickButtons", desc = "Moved buttons keep their place",
			get = function() return Buttons.QuickGrid().gap end, set = function(v) Buttons.SetQuickGrid("gap", v) end,
		})
	end
	ui.Button("+ Quick button", function() ns.AddQuick() end, { disabled = function() if not ns.AddQuick then return "" end end })
	blizzardButton(ui, page.content:GetParent())
	ui.Button("Reset whole layout", function() ns.Confirm(RESET_TEXT, function() EM.ResetAll() if not InCombatLockdown() then ns.HudReset() end end) end)
end

Hub.AddPage("layout", { title = "Layout", icon = "Interface\\AddOns\\ForeverGo\\Art\\tab_layout", order = 10, hint = " ", build = build })
