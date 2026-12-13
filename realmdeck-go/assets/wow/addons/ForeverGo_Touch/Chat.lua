local ns = ForeverGoUI
if not (ns and ns.app) then return end
-- Chat preview: ChatFrame1 shrinks to a few lines while no edit box is active and returns to its own height while typing,
-- while Edit Mode is open, and when the feature is off. Own logic, no Edit Mode layout writes.

local PADDING = 8
-- Android's keyboard covers the bottom ~42% of a phone in landscape: while typing, the chat sits at the top centre.
local LIFT_Y = 40
local openHeight, folded, typing, home

local function editModeOpen() return EditModeManagerFrame and (EditModeManagerFrame.editModeActive or (EditModeManagerFrame.IsShown and EditModeManagerFrame:IsShown())) end

local function foldedHeight()
	local _, size = ChatFrame1:GetFont()
	return ns.Get("chatPreviewLines") * (size or 14) + PADDING
end

local function unfold()
	if not folded then return end

	folded = false
	ChatFrame1:SetHeight(openHeight)
end

local function lift(on)
	on = not not on
	if on == not not home then return end

	if on then
		home = { ChatFrame1:GetPoint(1) }
		ns.Raw(ChatFrame1, "ClearAllPoints")
		ns.Raw(ChatFrame1, "SetPoint", "TOP", UIParent, "TOP", 0, -ns.Dp(LIFT_Y))
	else
		ns.Raw(ChatFrame1, "ClearAllPoints")
		ns.Raw(ChatFrame1, "SetPoint", unpack(home))
		home = nil
	end
end

local function refresh()
	if not ChatFrame1 or not ns.CanTouch(ChatFrame1) then return end
	lift(typing and ns.Session() and not editModeOpen())
	if not ns.On("chatPreview") or typing or editModeOpen() then return unfold() end
	if folded then return ChatFrame1:SetHeight(foldedHeight()) end

	openHeight, folded = ChatFrame1:GetHeight(), true
	ChatFrame1:SetHeight(foldedHeight())
	if ChatFrame1.ScrollToBottom then ChatFrame1:ScrollToBottom() end
end

-- Blizzard resizes the frame itself when a layout applies, so the stored fold state is stale afterwards.
local function relayout()
	folded, home = false, nil
	if C_Timer and C_Timer.After then C_Timer.After(0, refresh) else refresh() end
end

ns.ChatRelayout = relayout
function ns.ChatLifted() return home ~= nil end

local function request() ns.AfterCombat("chat", refresh) end

local function setTyping(value) return function() typing = value request() end end

local hooked
local function hook()
	if hooked then return end

	hooked = true
	local owner = ChatFrameUtil or _G
	local activate, deactivate = ChatFrameUtil and "ActivateChat" or "ChatEdit_ActivateChat", ChatFrameUtil and "DeactivateChat" or "ChatEdit_DeactivateChat"
	if type(owner[activate]) == "function" then hooksecurefunc(owner, activate, setTyping(true)) end
	if type(owner[deactivate]) == "function" then hooksecurefunc(owner, deactivate, setTyping(false)) end
	if EditModeManagerFrame and EditModeManagerFrame.EnterEditMode then
		hooksecurefunc(EditModeManagerFrame, "EnterEditMode", request)
		hooksecurefunc(EditModeManagerFrame, "ExitEditMode", relayout)
	end
end

ns.Listen("FWT_READY", function() hook() typing = not not ACTIVE_CHAT_EDIT_BOX request() end)
ns.Listen("PLAYER_ENTERING_WORLD", function() hook() relayout() end)
ns.Listen("EDIT_MODE_LAYOUTS_UPDATED", relayout)
ns.Listen("FWT_ENABLED", request)
ns.Listen("FWT_SETTING", function(key) if key == "touch" or key == "addonUi" or key:find("^chatPreview") then request() end end)

-- The app's touch stick drives a virtual pad named like this (evshim), and the client announces it as it connects. Not news on
-- touch. A plain chat filter: no hook, nothing secure. Secret strings are left alone.
local PAD_NAME = "Xbox 360 Controller"
local addFilter = ChatFrameUtil and ChatFrameUtil.AddMessageEventFilter or ChatFrame_AddMessageEventFilter
local function padNotice(_, _, msg)
	if type(msg) ~= "string" or (issecretvalue and issecretvalue(msg)) then return false end

	return ns.Session() and msg:find(PAD_NAME, 1, true) ~= nil
end
if addFilter then addFilter("CHAT_MSG_SYSTEM", padNotice) end
