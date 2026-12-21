local _, ns = ...
if not ns.app then return end

-- App -> addon live control (D14). The app sends CTRL-SHIFT-<key>; a click binding on an insecure button runs the command.
-- Bound whenever the app runs a touch session, also while the session is off, so the app can switch it back on.
local KEYS = {
	SESSION_TOUCH = "CTRL-SHIFT-;", SESSION_PAD = "CTRL-SHIFT-'", SESSION_DESKTOP = "CTRL-SHIFT-,", RESYNC = "CTRL-SHIFT-.", RELOAD = "CTRL-SHIFT-/",
	WHEEL_ON = "CTRL-SHIFT-[", WHEEL_OFF = "CTRL-SHIFT-]", OPEN_HUB = "CTRL-SHIFT-\\",
}
-- Desktop = session off like the pad, but mouse+keyboard interface style. Kind is already restored (Core) before this file runs.
local function mkb() return ns.Session() or ns.SessionKind() == "desktop" end
local COMMANDS = {
	-- RealmDeck, 2026-12-12: unplugging the pad restores the selected HUD.
	SESSION_TOUCH = function()
		local classic = RealmDeckMobileDB and RealmDeckMobileDB.enabled == false
		ns.SetSession(not classic, classic and "desktop" or "touch")
	end,
	SESSION_PAD = function() ns.SetSession(false, "pad") end,
	SESSION_DESKTOP = function() ns.SetSession(false, "desktop") end,
	RESYNC = function() ns.Fire("FWT_ENABLED", ns.Session()) end,
	-- Quick menu Spellwheel switch; Settings.lua only carries it from the next launch.
	WHEEL_ON = function() ns.Set("wheel", true) end,
	WHEEL_OFF = function() ns.Set("wheel", false) end,
	-- Quick menu "Open ForeverGo settings"; the hub refuses in combat. In controller mode it is the voice button's Edit Mode.
	OPEN_HUB = function()
		local open = ns.Hub or ns.PadEdit
		if open then open.Open() end
	end,
}

-- Reload. C_UI.Reload is forbidden to addon code on this client (ADDON_ACTION_FORBIDDEN "Reload()", 2026-12-11), from a key or a
-- click alike. A secure macro button's /reload runs Blizzard's own slash handler on the player's key or tap, which is allowed:
-- the app's RELOAD key clicks it, and ns.CoverReload lays it over an addon "Reload UI" button. Parked off screen when unused.
local reload = CreateFrame("Button", "ForeverGoReload", UIParent, "SecureActionButtonTemplate")
reload:RegisterForClicks("AnyUp", "AnyDown")
local function park()
	reload:SetParent(UIParent)
	reload:ClearAllPoints()
	reload:SetPoint("TOPRIGHT", UIParent, "TOPLEFT", -10, 10)
	reload:SetSize(1, 1)
end
local function arm()
	if InCombatLockdown() then return ns.AfterCombat("reload-arm", arm) end

	reload:SetAttribute("type", "macro")
	reload:SetAttribute("macrotext", "/reload")
	park()
end
arm()

-- Out of combat only: covers [target] so a tap on it reloads. False in combat, where the caller's own click would be blocked.
function ns.CoverReload(target)
	if InCombatLockdown() then return false end

	reload:SetParent(target)
	reload:ClearAllPoints()
	reload:SetAllPoints(target)
	reload:SetFrameLevel(target:GetFrameLevel() + 5)
	return true
end

function ns.UncoverReload()
	if not InCombatLockdown() then park() end
end

local ctlOwner = CreateFrame("Frame", "ForeverywhereTouchCtlOwner")
local button = CreateFrame("Button", "ForeverywhereTouchCtl")
button:RegisterForClicks("AnyDown")
button:SetScript("OnClick", function(_, command)
	local run = COMMANDS[command]
	if run then run() end
end)

local function bind()
	if InCombatLockdown() then return ns.AfterCombat("ctl-bind", bind) end
	ClearOverrideBindings(ctlOwner)
	if not ns.Get("touch") then return end

	for command, key in pairs(KEYS) do
		if command == "RELOAD" then SetOverrideBindingClick(ctlOwner, true, key, "ForeverGoReload", "LeftButton") else SetOverrideBindingClick(ctlOwner, true, key, "ForeverywhereTouchCtl", command) end
	end
end

-- Runtime values go in as temp CVars where the client has C_CVar.SetTempCVar (looked up at the call, not by version): the
-- client never saves a temp value, so a crash cannot leave one in Config.wtf (Touchbars, MIT, Straw Dynamics / rollarz).
-- Without it, or when it refuses, the plain SetCVar as before.
local function setRuntime(name, value)
	local temp = C_CVar and C_CVar.SetTempCVar
	if temp and pcall(temp, name, value) then return end

	pcall(SetCVar, name, value)
end

-- Runtime pad/touch handoff. Set only when the value differs. pcall: an unknown CVar must not break the session switch.
-- Camera Following Style: the touch feel writes "never" (Config.wtf, feelCamera) so the camera only turns on a drag; with a pad
-- the left stick should swing it in behind the character like Blizzard's controller default ("smart": only while moving).
local function setFollow()
	if not GetCVar or not ns.Get("feelCamera") then return end

	local want = mkb() and "0" or "1"
	local have = GetCVar("cameraSmoothStyle")
	if tostring(have) ~= want then setRuntime("cameraSmoothStyle", want) end
end

-- A style written after FWT_READY leaves this load's UI built for the other style (the gamepad UI comes up tainted), so it asks
-- for a reload (ns.styleWritten). Plain SetCVar, not temp: the reload must find the new value, or it would write and ask again.
-- The app rewrites Config.wtf for the mode at every launch, so a saved value never outlives the session.
local styleReady

local function setStyle(live)
	if not GetCVar then return end

	local mouse = mkb()
	if not ns.Get(mouse and "touchStyle" or "padStyle") then return end

	local types = Enum and Enum.InputDeviceInterfaceType
	local want = tostring(mouse and (types and types.Mkb or 0) or (types and types.Gamepad or 1))
	local have = GetCVar("InputDeviceInterfaceStyle")
	if tostring(have) == want then return end

	pcall(SetCVar, "InputDeviceInterfaceStyle", want)
	if not live then return end

	ns.styleWritten = true
	ns.UpdateReload()
end

ns.Listen("PLAYER_LOGIN", bind)
ns.Listen("FWT_SETTING", function(key) if key == "touch" then bind() end end)

ns.Listen("FWT_ENABLED", function(on)
	-- ns.Secure is ForeverGo_Touch's.
	if ns.Secure then
		ns.AfterCombat("secure", function()
			ns.Secure:SetAttribute("session", on and 1 or 0)
			ns.Secure:SetShown(on)
		end)
	end
	local live = styleReady
	ns.AfterCombat("style", function() setStyle(live) end)
	ns.AfterCombat("follow", setFollow)
end)

-- Once saved variables are in (FWT_READY): the mode is known only then, and a style written from a wrong guess reloads the UI on
-- this client. A CVar that already matches is not written. In combat (a /reload mid-fight) it waits.
ns.Listen("FWT_READY", function()
	styleReady = true
	ns.AfterCombat("style", function() setStyle(false) end)
	ns.AfterCombat("follow", setFollow)
end)

-- The client is closing: the player's own CVars go back, so the account copy it uploads holds theirs, not the touch feel the app wrote
-- into Config.wtf. Not PLAYER_LOGOUT: a /reload fires that too and then plays on with these values. closingClient is false on /reload
-- and on logout to character select. The UI is torn down by now, so no Blizzard code reads them tainted. false = the client default.
ns.Listen("ADDONS_UNLOADING", function(closingClient)
	if not closingClient then return end

	for name, value in pairs(type(ns.app.cvarRestore) == "table" and ns.app.cvarRestore or {}) do
		local want = value or GetCVarDefault(name)
		if want ~= nil and tostring(GetCVar(name)) ~= tostring(want) then pcall(SetCVar, name, want) end
	end
end)
