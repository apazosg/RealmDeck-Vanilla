local _, ns = ...
if not ns.app then return end

-- /ftui (/forevergo, /fgo). The Options > AddOns page and `open` are touch only (ForeverGo_Touch/TouchCore.lua).
-- ns.OPTION_ROWS: every key in ns.DEFAULTS with its label and kind (check, or slider with min/max/step), for the hub pages.

local DUMP_SYSTEMS = { "MinimapCluster", "ObjectiveTrackerFrame", "BuffFrame", "DebuffFrame", "ChatFrame1", "MicroMenuContainer", "BagsBar" }

local function check(key, label) return { key = key, label = label, kind = "check" } end
local function slider(key, label, min, max, step) return { key = key, label = label, kind = "slider", min = min, max = max, step = step } end

local ROWS = {
	{ header = "Master" },
	check("touch", "Touch mode"),
	check("addonUi", "Touch interface (everything below)"),
	{ header = "Game windows" },
	check("dockLeft", "Dock windows on the left, scaled"),
	check("oneWindow", "One window at a time"),
	slider("windowScale", "Window scale", 1, 2.4, 0.05),
	check("dim", "Dim behind the docked window"),
	slider("dimAlpha", "Dim strength", 0.1, 0.8, 0.05),
	check("bigClose", "Bigger close targets"),
	check("winCharacter", "Character and inspect"),
	check("winSpells", "Spellbook, talents, trainer"),
	check("winMap", "World map and quest log"),
	check("winSocial", "Friends, guild, communities"),
	check("winGroup", "Group finder"),
	check("winCollections", "Collections, journal, achievements"),
	check("winNpc", "Vendors, quests, mail, trade"),
	check("winBank", "Bank and auction house"),
	check("winMenus", "Game menu, options, popups"),
	check("winOther", "Other windows"),
	{ header = "Bags" },
	check("bags", "Dock bags on the left"),
	check("combinedBags", "One combined bag"),
	slider("bagScale", "Bag scale", 1, 2.6, 0.05),
	{ header = "Game HUD" },
	check("hud", "Use the touch HUD layout"),
	check("hudTracker", "Move the objective tracker"),
	check("questBox", "Use the ForeverGo quest box"),
	check("hudMinimap", "Move the minimap"),
	check("hudBuffs", "Move buffs and debuffs"),
	check("hudChat", "Move the chat window"),
	check("hudMicroMenu", "Move the micro menu and bags bar"),
	{ header = "Chat" },
	check("chatPreview", "Fold chat to a short preview"),
	slider("chatPreviewLines", "Preview lines", 1, 8, 1),
	{ header = "Extras" },
	check("beacon", "Window-open beacon pixel"),
	{ header = "Spellwheel and buttons" },
	check("wheel", "Spellwheel"),
	check("wheelFold", "Hide the 1st row (inner 5) with no target"),
	check("wheelRow3Hide", "Hide the 2nd row (outer 7) with no target"),
	check("wheelEmptyFade", "Show empty slots faintly"),
	check("quickButtons", "Quick buttons"),
	check("petCluster", "Pet button ring"),
	{ header = "Touch interface" },
	check("hudHideBars", "Hide the stock action bars"),
	check("hudUnitFrames", "Place player, target and cast bar"),
	check("winSideFit", "Shrink wide windows to fit the dock"),
	check("itemMenu", "Large item menu"),
	check("touchStyle", "Mouse interface style while touching"),
	check("padStyle", "Gamepad interface style with a controller"),
	{ header = "Game feel" },
	check("feelTargeting", "Touch-friendly targeting and interaction"),
	check("feelCamera", "Direct camera (no smoothing)"),
	check("autoLoot", "Auto loot"),
	check("castOnDown", "Cast on press"),
	check("stickLock", "Lock the stick in place"),
	check("bigNameplates", "Large nameplates"),
	check("hideTutorials", "Hide tutorial pop-ups"),
}
ns.OPTION_ROWS = ROWS

local function say(msg) ns.Print(msg) end

local function fractions(frame)
	local left, top, right, bottom = frame:GetLeft(), frame:GetTop(), frame:GetRight(), frame:GetBottom()
	if not (left and top and right and bottom) then return nil end

	local w, h = ns.Screen()
	local k = frame:GetEffectiveScale() / UIParent:GetEffectiveScale()
	local function round(v) return math.floor(v * 1000 + 0.5) / 1000 end

	return { scale = round(frame:GetScale()), left = round(left * k / w), top = round(1 - top * k / h), right = round(right * k / w), bottom = round(1 - bottom * k / h) }
end

local function dumpNames()
	local names = {}
	for name in pairs(type(UIPanelWindows) == "table" and UIPanelWindows or {}) do names[#names + 1] = name end
	table.sort(names)
	names[#names + 1] = "ContainerFrameCombinedBags"
	for i = 1, 13 do names[#names + 1] = "ContainerFrame" .. i end
	for _, name in ipairs(DUMP_SYSTEMS) do names[#names + 1] = name end

	return names
end

local function dump()
	local result, shown = {}, 0
	for _, name in ipairs(dumpNames()) do
		local frame = _G[name]
		local box = type(frame) == "table" and frame.IsShown and frame:IsShown() and fractions(frame)
		if box then
			result[name] = box
			shown = shown + 1
			say(string.format("%s: scale %.2f  L %.3f  T %.3f  R %.3f  B %.3f", name, box.scale, box.left, box.top, box.right, box.bottom))
		end
	end
	if ns.db then ns.db.lastDump = result end
	if shown == 0 then say("dump: no managed window, bag or HUD system is shown") end
end

local function beaconString()
	local bits = ns.BeaconBits and ns.BeaconBits()
	if type(bits) == "string" then return bits end
	if type(bits) ~= "table" then return string.rep("-", 25) end

	local out = {}
	for i = 1, 25 do out[i] = bits[i] and bits[i] ~= 0 and "1" or "0" end

	return table.concat(out)
end

local function blockedText(row)
	return string.format("%s %s t=%s combat=%s", row.addon, row.func, tostring(row.t), tostring(row.combat))
end

local function layoutText(row)
	return string.format("#%s %s style=%s session=%s %s t=%s", tostring(row.index), row.name, tostring(row.style), row.session, row.reason, tostring(row.t))
end

local function printTail(tag, list, text)
	if type(list) ~= "table" or #list == 0 then return say(tag .. ": none") end

	for i = math.max(1, #list - 4), #list do say(tag .. ": " .. text(list[i])) end
end

local function status()
	for _, line in ipairs(ns.Status()) do say(line) end
	local w, h = ns.Screen()
	say(string.format("touch %s  addonUi %s  dockLeft %s  stamp %s", tostring(ns.Get("touch")), tostring(ns.Get("addonUi")), tostring(ns.On("dockLeft")), tostring(ns.app.stamp)))
	-- ns.Dock lives in ForeverGo_Touch.
	local dock = ns.Dock and ns.Dock()
	if dock then say(string.format("screen %.0f x %.0f  dock L %.0f R %.0f T %.0f topWide %.0f narrowR %.0f B %.0f", w, h, dock.left, dock.right, dock.top, dock.topWide, dock.narrowRight, dock.bottom)) end
	say(string.format("windowScale %s  panelRight %s", tostring(ns.Get("windowScale")), tostring(ns.PanelRight())))
	say(string.format("session %s  page %s  beacon %s", tostring(ns.Session()), tostring(ns.char and ns.char.page or "-"), beaconString()))
	local db = ns.db
	printTail("blocked", db and db.blocked, blockedText)
	printTail("layout", db and db.layoutDiag, layoutText)
end

-- /fgo pad: what the game sees of gamepads, read only. An empty list in touch mode after a stick push is the AFK pad drop.
local function pad()
	local api = C_GamePad or {}
	local ok, ids = pcall(api.GetAllDeviceIDs)
	local list = ok and type(ids) == "table" and table.concat(ids, ",") or "?"
	say(string.format("pads {%s}  active %s  enabled %s  GamePadEnable %s", list, tostring(api.GetActiveDeviceID and api.GetActiveDeviceID()),
		tostring(api.IsEnabled and api.IsEnabled()), tostring(GetCVar("GamePadEnable"))))
end

local function setScale(arg)
	local value = tonumber(arg)
	if not value then return say("scale <1.0-2.4>") end

	ns.Set("windowScale", math.max(1, math.min(2.4, value)))
	say("windowScale " .. ns.Get("windowScale"))
end

local function handle(input)
	local cmd, rest = (input or ""):lower():match("^%s*(%S*)%s*(.-)%s*$")
	if cmd == "" then
		if ns.Hub then return ns.Hub.Open() end

		return say("ForeverGo settings are in touch mode. /fgo edit moves the voice button.")
	end
	if cmd == "on" or cmd == "off" then
		ns.SetSessionOff(cmd == "off")
		return say(cmd == "off" and "off until /ftui on or reload" or "on")
	end
	if cmd == "scale" then return setScale(rest) end
	if cmd == "pad" then return pad() end
	if cmd == "status" then return status() end
	if cmd == "open" then
		if not ns.OpenWindow then return say("open is in touch mode") end

		return ns.OpenWindow(rest)
	end
	if cmd == "dump" then return dump() end
	if cmd == "hud" then
		for _, line in ipairs(ns.HudReport and ns.HudReport() or { "hud is not loaded" }) do say(line) end
		return
	end
	if cmd == "edit" then
		local edit = ns.EditMode or ns.PadEdit
		if not (edit and edit.Toggle) then return say("edit mode is not loaded") end

		return edit.Toggle()
	end
	if cmd == "diag" and rest == "clear" then
		if ns.db then ns.db.blocked, ns.db.layoutDiag = nil, nil end
		return say("diag cleared")
	end

	say("/ftui [on|off|scale <n>|status|pad|open <window>|dump|hud|edit|diag clear]")
end

SLASH_FTUI1 = "/ftui"
SLASH_FTUI2 = "/forevergo"
SLASH_FTUI3 = "/fgo"
SlashCmdList.FTUI = handle
