local _, ns = ...
if not ns.app then return end

-- Touch haptics ride the beacon (the game drops gamepad rumble while the mouse is its active input, and a touch is a mouse
-- click): a press of one of our buttons flips the press bit (one tap in the app, like its Jump button), a failed cast or a
-- red error flips the error bit (two taps).
local TAP_GAP, ERROR_GAP = 0.05, 0.25
local lastTap, lastError = 0, -1

function ns.HapticTap()
	if not (ns.Session() and ns.BeaconPress) or GetTime() - lastTap < TAP_GAP then return end

	lastTap = GetTime()
	ns.BeaconPress()
end

local function onError()
	if not (ns.Session() and ns.BeaconError) or GetTime() - lastError < ERROR_GAP then return end

	lastError = GetTime()
	ns.BeaconError()
end

local frame = CreateFrame("Frame")
frame:RegisterUnitEvent("UNIT_SPELLCAST_FAILED", "player")
frame:RegisterEvent("UI_ERROR_MESSAGE")
frame:SetScript("OnEvent", onError)
