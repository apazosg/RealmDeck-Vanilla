local ns = ForeverGoUI
if not (ns and ns.app) then return end

-- The hub's Spellwheel page (design §2.4). Geometry rows go through Wheel.SetGeo: a refusal (the 4 dp gap guard) keeps the
-- value and shows why under the stepper. The hub is closed in combat; a change made from elsewhere then lays out after it.
local Wheel = ns.Wheel
local LIMITS = Wheel.LIMITS
local HINT = "Changes apply now; in combat they apply after combat."

local register

-- mul shows a value scaled (the cluster scale as a percent); steps and limits come from Wheel.LIMITS.
local function stepper(ui, key, label, opts, mul)
	mul = mul or 1
	local limit = LIMITS[key]
	opts.min, opts.max, opts.step = limit[1] * mul, limit[2] * mul, limit[3] * mul
	opts.get = function() return Wheel.GetGeo()[key] * mul end
	opts.set = function(v) return Wheel.SetGeo({ [key] = v / mul }) end

	return ui.Stepper(key, label, opts)
end

local function dp(ui, key, label, desc) return stepper(ui, key, label, { unit = " dp", desc = desc }) end

-- Linking or reset changes which rows exist and clears stale refusals, so the page is built again.
local function setLink(on)
	local ok, why = Wheel.SetGeo({ linkSlots = on })
	if not ok then return ns.Print(why) end

	register()
end

local function build(_, ui)
	ui.Section("Spellwheel")
	ui.Toggle("wheel", "Spellwheel", { desc = "Also in the quick menu" })
	stepper(ui, "scale", "Cluster scale", { unit = "%", fmt = "%.0f" }, 100)

	ui.Section("Buttons")
	stepper(ui, "mainSize", "Main button size", { unit = " dp" })
	ui.Toggle("linkSlots", "Same size for both rows", { get = function() return Wheel.GetGeo().linkSlots end, set = setLink })
	if Wheel.GetGeo().linkSlots then
		dp(ui, "innerSlot", "Spell button size")
	else
		dp(ui, "innerSlot", "Inner row size")
		dp(ui, "outerSlot", "Outer row size")
	end
	stepper(ui, "innerN", "Inner row buttons", {})
	stepper(ui, "outerN", "Outer row buttons", { desc = "0 turns the row off" })

	ui.Section("Shape")
	dp(ui, "innerGap", "Main to inner row", "Gap, edge to edge")
	dp(ui, "rowGap", "Between rows", "Gap, edge to edge")
	stepper(ui, "arcStart", "Arc start", { unit = "°" })
	stepper(ui, "arcSpan", "Arc span", { unit = "°" })
	stepper(ui, "pages", "Pages", { desc = "Swipe the wheel to turn them" })

	ui.Section("Display")
	ui.Toggle("wheelFold", "Hide inner row with no target")
	ui.Toggle("wheelRow3Hide", "Hide outer row with no target")
	ui.Toggle("wheelEmptyFade", "Show empty slots faintly")
	ui.Toggle("wheelShadow", "Background shadow", { desc = "Helps the buttons read on bright ground" })

	ui.Button("Reset wheel", function()
		Wheel.ResetGeo()
		register()
	end)
end

local SPEC = { title = "Spellwheel", icon = "Interface\\AddOns\\ForeverGo\\Art\\tab_wheel", order = 20, hint = HINT, build = build }
register = function() ns.Hub.AddPage("wheel", SPEC) end
register()
