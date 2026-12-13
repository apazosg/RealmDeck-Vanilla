local _, ns = ...
if not ns.app then return end
local owner = CreateFrame("Frame", "ForeverywhereTouchFrame")
-- Slot, wheel and utility chords are gone (D24): the addon draws its own buttons. Only keys WoW cannot click remain.
local BINDINGS = { { "CTRL-SHIFT-F1", "INTERACTTARGET" }, { "CTRL-SHIFT-F3", "TOGGLEAUTORUN" } }

local function apply()
	if InCombatLockdown() then return ns.AfterCombat("bindings", apply) end
	ClearOverrideBindings(owner)
	if not ns.Get("touch") then return end
	if not ns.Session() then return end

	for _, binding in ipairs(BINDINGS) do SetOverrideBinding(owner, true, binding[1], binding[2]) end
end

SLASH_FWTOUCH1 = "/fwtouch"
SlashCmdList.FWTOUCH = function(msg)
	if (msg or ""):lower():match("^%s*rail") then
		for _, line in ipairs(ns.Buttons and ns.Buttons.RailDebug and ns.Buttons.RailDebug() or {}) do print(line) end
		return
	end
	if (msg or ""):lower():match("^%s*party") then return ns.HudPartyDebug and ns.HudPartyDebug() end
	for _, binding in ipairs(BINDINGS) do
		print(binding[1] .. " = " .. (GetBindingAction(binding[1], true) or ""))
	end
end

ns.Listen("PLAYER_LOGIN", apply)
ns.Listen("FWT_SETTING", function(key) if key == "touch" then apply() end end)
ns.Listen("FWT_ENABLED", apply)
