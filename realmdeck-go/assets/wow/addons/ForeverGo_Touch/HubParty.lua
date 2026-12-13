local ns = ForeverGoUI
if not (ns and ns.app) then return end

-- Party page: the party and raid frames' size, from our own storage (ns.HudGroupScale, per character). Their style, width and
-- border stay whatever the active Blizzard Edit Mode layout says.

local function off() if not (ns.On("hud") and ns.On("hudUnitFrames")) then return "Needs HUD › Unit frames on" end end

ns.Hub.AddPage("party", {
	title = "Party",
	icon = "Interface\\AddOns\\ForeverGo\\Art\\tab_party",
	order = 60,
	hint = "Group frames in the ForeverGo HUD. Their style and width come from Blizzard Edit Mode.",
	build = function(_, ui)
		local range = ns.HUD_GROUP_SCALE
		ui.Section("Group frames")
		ui.Stepper("groupScale", "Group frames size", {
			min = range.min, max = range.max, step = 5, unit = "%", desc = "Party and raid frames", disabled = off,
			get = function() return ns.HudGroupScale() end, set = function(v) return ns.HudGroupScale(v) end,
		})

		ui.Section("Help")
		ui.Button("Show group frame details", function() ns.HudPartyDebug() end)
	end,
})
