local ns = ForeverGoUI
if not (ns and ns.app) then return end

-- The hub's What's new page: one section per version, newest first, one bullet per line. The newest version counts as
-- seen once the page is opened (ns.db.whatsNewSeen); until then spec.badge() is true for the tab's "new" marker. A version
-- with no items is never new.
local NEWS = {
	{ version = "0.4.0", date = "2026-12-09", items = {
		"The addon is now called ForeverGo, like the app. Your settings, layout and quick buttons came along.",
		"New ForeverGo settings window: open it from the side rail, the app's quick menu, or /forevergo.",
		"Spellwheel page: cluster scale, main and spell button size, buttons per row, gaps and 1 to 4 pages, saved per character.",
		"Layout page: move, scale and hide HUD elements right in the settings window.",
		"Buttons and Actions pages: set what each button does and drag spells, items and macros onto the wheel.",
		"Party page: party frame width, height and border.",
		"Spell buttons turn red when your target is out of range.",
		"Buffs and debuffs sit top right like the controller layout, and a new aura shows its tooltip for a few seconds.",
		"Controller mode: the camera follows the left stick.",
		"Settings you change here are kept: the app no longer resets them, and it saves before closing the game.",
	} },
}

local GAP, INDENT = 4, 8
local EMPTY = "No notes for this version yet."

local WhatsNew = { NEWS = NEWS }
ns.WhatsNew = WhatsNew

function WhatsNew.IsNew()
	local top = NEWS[1]
	if not (top and ns.db and #top.items > 0) then return false end

	return ns.db.whatsNewSeen ~= top.version
end

-- A wrapped text block at the page's cursor; the hub's Info row is one line high.
local function note(page, text)
	local fs = page.content:CreateFontString(nil, "ARTWORK", "GameFontHighlight")
	fs:SetJustifyH("LEFT")
	fs:SetWidth(page.content:GetWidth() - 2 * INDENT)
	fs:SetText(text)
	fs:SetPoint("TOPLEFT", INDENT, -page.y)
	page.y = page.y + fs:GetStringHeight() + 2 * GAP
	page.content:SetHeight(page.y)
end

local function build(page, ui)
	for _, entry in ipairs(NEWS) do
		local date = entry.date ~= "" and entry.date
		ui.Section(date and entry.version .. " · " .. date or entry.version)
		for _, item in ipairs(entry.items) do note(page, "• " .. item) end
		if #entry.items == 0 then note(page, EMPTY) end
	end
	if NEWS[1] then ns.db.whatsNewSeen = NEWS[1].version end
end

ns.Hub.AddPage("whatsnew", { title = "What's new", icon = "Interface\\AddOns\\ForeverGo\\Art\\tab_whatsnew", order = 80, hint = "Changes in recent ForeverGo versions.", badge = WhatsNew.IsNew, build = build })
