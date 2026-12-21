local ns = ForeverGoUI
if not (ns and ns.app) then return end

-- Touch-friendly CVars (soft targeting, camera, auto loot, nameplates, tutorials) are written into Config.wtf by the app
-- before launch (TouchCVars), never set here: a CVar set from addon Lua taints every Blizzard read of it.

-- No HelpTip calls from here either: HelpTip:ForceHideAll() run from addon code taints the HelpTip pool, and
-- CharacterFrame:ShowSubFrame then fails on secret values. showTutorials = 0 (app) stops new tips.

-- Blizzard anchors the default tooltip bottom-right, right over the Spellwheel. In the touch session it sits low over the chat
-- like our own tooltips (Hud.lua ns.TipPlace: bottom-left on the chat box's bottom-left), top centre when the HUD is off. With
-- the hub open it goes right of the rail (RAIL dp: the 36 unit tabs at the hub's 0.8, and a gap). Anchored to UIParent only,
-- never to our frame.
local RAIL = 36
hooksecurefunc("GameTooltip_SetDefaultAnchor", function(tooltip)
	if not ns.Session() then return end

	tooltip:ClearAllPoints()
	local hub = _G.ForeverGoHub
	if hub and hub:IsShown() and hub:GetRight() then
		local x = hub:GetRight() * hub:GetEffectiveScale() / UIParent:GetEffectiveScale() + ns.Dp(RAIL)
		return tooltip:SetPoint("TOPLEFT", UIParent, "TOPLEFT", x, -ns.Dp(64))
	end
	local chat = ns.On and ns.On("hud") and ns.HudRects and ns.HudRects().chat
	if chat then return tooltip:SetPoint("BOTTOMLEFT", UIParent, "TOPLEFT", chat.l, -chat.b) end

	tooltip:SetPoint("TOP", UIParent, "TOP", 0, -ns.Dp(64))
end)
