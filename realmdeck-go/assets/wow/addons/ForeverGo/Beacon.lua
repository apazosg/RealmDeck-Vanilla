local _, ns = ...
if not ns.app then return end
-- 31 black/white cells along the bottom-left of the game frame, read back by the app's BeaconReader (layout: iteration2.md 4.6,
-- one payload cell more since bit 24). Payload bit n sits in cell n + 4 (0-based); the Lua index of a 0-based cell is cell + 1.
-- The client runs Lua 5.1: no bit operators, so bits are plain arithmetic.
local CELLS, CELL_PX, PAYLOAD = 31, 4, 25
local DOCK_STEPS, HOVER_TICK = 63, 0.03
local WHITE = "Interface\\Buttons\\WHITE8X8"
local ALERT_KIND = {
	CHAT_MSG_WHISPER = 0, CHAT_MSG_BN_WHISPER = 0,
	PARTY_INVITE_REQUEST = 1, TRADE_SHOW = 1,
	READY_CHECK = 2, LFG_PROPOSAL_SHOW = 2,
	RESURRECT_REQUEST = 3, CONFIRM_SUMMON = 3,
}

local beacon = CreateFrame("Frame", "ForeverywhereTouchBeacon", UIParent)
beacon:SetFrameStrata("TOOLTIP")
beacon:SetPoint("BOTTOMLEFT", UIParent, "BOTTOMLEFT", 0, 0)

local cells, painted = {}, {}
for i = 1, CELLS do
	cells[i] = beacon:CreateTexture(nil, "OVERLAY")
	cells[i]:SetTexture(WHITE)
end

local hover, bagsOpen, bookOpen = false, false, false
local addonEdit, alertFlip, alertKind, pressFlip, errorFlip = false, false, 0, false, false
local sampler

-- Blizzard's own list of open bags (the frame names differ between clients). Touch only: a controller session only reads Blizzard frames, and not these.
local function bagShown()
	if not ns.Session() then return false end

	local manager = ContainerFrameSettingsManager
	local ok, shown = pcall(function() return manager and #manager:GetBagsShown() > 0 end)
	return ok and shown or false
end

local function hoverNow()
	local focus = (GetMouseFoci() or {})[1] or (GetMouseFocus and GetMouseFocus())
	return focus ~= nil and focus ~= WorldFrame
end

local function editOpen()
	local manager = EditModeManagerFrame
	return addonEdit or not not (manager and (manager.editModeActive or (manager.IsShown and manager:IsShown())))
end

-- Only an edit box that really holds keyboard focus counts: ACTIVE_CHAT_EDIT_BOX can stay set after a chat style hides
-- the box, and an EditBox that is merely shown (bag or spellbook search) must not raise the Android keyboard.
local function hasFocus(box)
	local ok, focused = pcall(function() return box and box:HasFocus() end)
	return ok and focused == true
end

local function focused()
	if hasFocus(ACTIVE_CHAT_EDIT_BOX) then return ACTIVE_CHAT_EDIT_BOX end
	local box = GetCurrentKeyBoardFocus()
	if hasFocus(box) then return box end
end

local function typing() return focused() ~= nil end

local function gamepadUI() return not not (InputUtil and InputUtil.IsGamepadUIEnabled and InputUtil.IsGamepadUIEnabled()) end

-- The game lists no gamepad. After a long AFK it can drop the app's virtual pad and never list it again; the app re-plugs it
-- (only once the stick has claimed the pad this run, so a fresh login without a push stays pad-free).
local function noPad()
	local ok, ids = pcall(C_GamePad and C_GamePad.GetAllDeviceIDs)
	return ok and type(ids) == "table" and #ids == 0
end

-- One screen pixel in UIParent units (same factor as the PixelUtil math in ForeverControllerTweaks).
local function pixel()
	local _, height = GetPhysicalScreenSize()
	return 768 / ((height > 0 and height or 768) * UIParent:GetEffectiveScale())
end

-- Right edge of the left UI column (docked panel or bags) as 0..63, most significant bit first (cell 14 holds the high bit);
-- 0 when nothing is open. The app treats a finger that lands left of it as a UI drag (spell pickup), never a camera turn.
local function bagRight()
	if not ns.Session() then return 0 end

	local manager = ContainerFrameSettingsManager
	local ok, frames = pcall(function() return manager and manager:GetBagsShown() end)
	local right = 0
	for _, frame in ipairs(ok and frames or {}) do
		local r = frame:GetRight()
		if r and not (issecretvalue and issecretvalue(r)) then right = math.max(right, r * frame:GetEffectiveScale() / UIParent:GetEffectiveScale()) end
	end
	return right
end

-- Our touch spellbook (Spellbook.lua) counts as a docked window: the app hides the stick under it and treats a finger in it as UI.
local function bookRight() return ns.Book and ns.Book.Right() or 0 end

-- The hub docks like a window while it sits on the left; on the right its right edge would mark the whole screen as UI.
local function hubRight()
	local f = ForeverGoHub
	if not (ns.Hub and ns.Hub.IsOpen() and f) then return 0 end

	local k = f:GetEffectiveScale() / UIParent:GetEffectiveScale()
	if (f:GetLeft() or 0) * k > ns.Screen() / 2 then return 0 end

	return (f:GetRight() or 0) * k
end

local function dockValue()
	local right = math.max(ns.PanelRight() or 0, bagRight(), bookRight(), hubRight())
	if right <= 0 then return 0 end

	local width = ns.Screen()
	return math.min(DOCK_STEPS, math.floor(right / width * DOCK_STEPS + 0.5))
end

local function encode()
	local bits, dock = {}, dockValue()
	local function put(bit, on) bits[bit] = on and 1 or 0 end

	put(0, ns.Session())
	put(1, ns.PanelRight() ~= nil or bagsOpen or bookRight() > 0)
	put(2, hover)
	put(3, typing())
	put(4, editOpen())
	put(5, gamepadUI())
	-- Blizzard's terms: the beacon carries UI state only. Combat, health and spell targeting never leave the game, so the
	-- app can't react to combat (this client also hides those values from addons on purpose).
	put(6, false)
	put(7, false)
	-- Bit 8 (once spell targeting, never sent): UI state, the game has no gamepad listed.
	put(8, ns.Session() and noPad())
	put(9, GetCursorInfo() ~= nil)
	for k = 0, 5 do put(10 + k, math.floor(dock / 2 ^ (5 - k)) % 2 == 1) end
	put(16, alertFlip)
	put(17, alertKind >= 2)
	put(18, alertKind % 2 == 1)
	-- UI state, not combat: the main button's icon says "interact" (Context.lua: a soft interact in reach, or a lootable or
	-- interactable target, native's rows 2-5), so the app puts the real Interact key over it.
	put(19, ns.Context and ns.Context.Kind() == "interact" or not ns.Context and select(2, pcall(UnitExists, "softinteract")) == true)
	put(20, ns.Hub and ns.Hub.IsOpen())
	-- Hub edits reach SavedVariables only on a reload or logout: the app reloads before it stops the game.
	put(21, ns.IsDirty())
	-- UI state: flips on every touch press of one of our buttons, so the app taps the phone like its own Jump button.
	put(22, pressFlip)
	-- The one exception to UI-only, the user's call (2026-12-11): flips on a failed cast or a red error, so the app can tap
	-- twice. It carries no spell, unit, value or message, and the app never acts on it beyond the haptic.
	put(23, errorFlip)
	-- The mode changed since this UI load, or the voice button's Edit Mode saved: the app sends RELOAD (Core ns.reloadWanted).
	put(24, ns.reloadWanted)

	local ones = 0
	for n = 0, PAYLOAD - 1 do ones = ones + bits[n] end

	return bits, ones % 2
end

-- Geometry only moves with the UI scale or display size (FWT_SCREEN); a refresh just recolours the cells that changed.
local function layout()
	local size = CELL_PX * pixel()
	beacon:SetSize(CELLS * size, size)
	for i = 1, CELLS do
		cells[i]:SetSize(size, size)
		cells[i]:SetPoint("BOTTOMLEFT", beacon, "BOTTOMLEFT", (i - 1) * size, 0)
	end
end

local function paint()
	local bits, parity = encode()
	local values = { 1, 0, 1, 1 }
	for n = 0, PAYLOAD - 1 do values[n + 5] = bits[n] end
	values[CELLS - 1], values[CELLS] = parity, 1

	for i = 1, CELLS do
		local v = values[i]
		if painted[i] ~= v then
			painted[i] = v
			cells[i]:SetVertexColor(v, v, v)
		end
	end
end

-- Strip v2 (slashplayed.md 3 and ideas 6 and 8): 48 colour cells right after the 31 above, 3 bits each (red, green and
-- blue fully on or off, so a 16-bit or dithered surface still reads). A frame is 18 bytes, most significant bit first:
-- 'G', version 2, seq, chunk index * 16 + chunk count, 12 payload bytes, Fletcher-16 over the 16 before it (sum2, sum1).
-- seq moves on whenever the message changes; a message over 12 bytes shows one chunk per frame.
-- The strip has no parent: a movie or cinematic hides UIParent, and the movie signal must stay on screen through it.
local V2_CELLS, V2_CHUNK, V2_MAGIC, V2_VERSION = 48, 12, 0x47, 2
local strip = CreateFrame("Frame", "ForeverGoBeaconV2")
strip:SetFrameStrata("TOOLTIP")
local stripCells, stripPainted = {}, {}
for i = 1, V2_CELLS do
	stripCells[i] = strip:CreateTexture(nil, "OVERLAY")
	stripCells[i]:SetTexture(WHITE)
end

local message, seq, chunk, chunks, watching = "", 0, 0, 1, false

local function fletcher(bytes)
	local a, b = 0, 0
	for _, x in ipairs(bytes) do
		a = (a + x) % 255
		b = (b + a) % 255
	end

	return b, a
end

-- Cell values 0-7 (red * 4 + green * 2 + blue) of one frame; chunk is the payload slice, padded with zeros.
local function frameCells(frameSeq, index, count, bytes)
	local body = { V2_MAGIC, V2_VERSION, frameSeq % 256, index * 16 + count }
	for n = 1, V2_CHUNK do body[4 + n] = bytes[n] or 0 end
	body[17], body[18] = fletcher(body)

	local bits = {}
	for _, x in ipairs(body) do
		for k = 7, 0, -1 do bits[#bits + 1] = math.floor(x / 2 ^ k) % 2 end
	end
	local out = {}
	for i = 1, V2_CELLS do out[i] = bits[3 * i - 2] * 4 + bits[3 * i - 1] * 2 + bits[3 * i] end

	return out
end

-- Shown and not asking "skip?": Escape opens that dialog, and while it is up a tap must reach its buttons.
local function playing(frame, dialog) return frame and frame:IsShown() and not (frame[dialog] and frame[dialog]:IsShown()) end
local function movie() return not not (playing(MovieFrame, "CloseDialog") or playing(CinematicFrame, "closeDialog")) end
local function movieShown() return not not (MovieFrame and MovieFrame:IsShown() or CinematicFrame and CinematicFrame:IsShown()) end

local function u16(v)
	local n = math.floor(math.max(0, math.min(1, v)) * 65535 + 0.5)
	return math.floor(n / 256), n % 256
end

-- Focused edit box as screen fractions, y from the top: left, top, right, bottom. The app pans the game over the keyboard.
local function boxBytes(box)
	local ok, l, b, w, h = pcall(function() return box:GetRect() end)
	if not (ok and l and h) or issecretvalue and issecretvalue(l) then return nil end

	local k, scale = box:GetEffectiveScale(), UIParent:GetEffectiveScale()
	local sw, sh = UIParent:GetWidth() * scale, UIParent:GetHeight() * scale
	local out = {}
	for _, v in ipairs({ l * k / sw, 1 - (b + h) * k / sh, (l + w) * k / sw, 1 - b * k / sh }) do
		local hi, lo = u16(v)
		out[#out + 1], out[#out + 2] = hi, lo
	end

	return out
end

-- Payload: flags (1 = movie playing, 2 = edit box rect follows), then the rect as four big-endian 16-bit fractions.
local function payload()
	local rect = typing() and boxBytes(focused())
	local bytes = { (movie() and 1 or 0) + (rect and 2 or 0) }
	for n = 1, 8 do bytes[n + 1] = rect and rect[n] or 0 end

	return bytes
end

local function paintStrip()
	local bytes = payload()
	local key = table.concat(bytes, ",")
	if key == message and chunks == 1 then return end

	if key ~= message then
		message, seq, chunk = key, (seq + 1) % 256, 0
		chunks = math.max(1, math.ceil(#bytes / V2_CHUNK))
	end

	local slice = {}
	for n = 1, V2_CHUNK do slice[n] = bytes[chunk * V2_CHUNK + n] end
	local values = frameCells(seq, chunk, chunks, slice)
	for i = 1, V2_CELLS do
		local v = values[i]
		if stripPainted[i] ~= v then
			stripPainted[i] = v
			stripCells[i]:SetVertexColor(math.floor(v / 4), math.floor(v / 2) % 2, v % 2)
		end
	end
end

local watchElapsed = 0
local function stripTick(_, dt)
	if chunks > 1 then
		chunk = (chunk + 1) % chunks
		paintStrip()
	end
	if not watching then return end

	watchElapsed = watchElapsed + dt
	if watchElapsed < HOVER_TICK then return end

	watchElapsed = 0
	watching = movieShown()
	paintStrip()
	if not (watching or chunks > 1) then strip:SetScript("OnUpdate", nil) end
end

-- OnUpdate only while it has work: a multi-chunk message, or a movie or cinematic that the Escape dialog can change.
local function arm() strip:SetScript("OnUpdate", (chunks > 1 or watching) and stripTick or nil) end

local function stripLayout()
	local _, height = GetPhysicalScreenSize()
	local size = CELL_PX * 768 / (height > 0 and height or 768)
	strip:SetSize(V2_CELLS * size, size)
	strip:SetPoint("BOTTOMLEFT", nil, "BOTTOMLEFT", CELLS * size, 0)
	for i = 1, V2_CELLS do
		stripCells[i]:SetSize(size, size)
		stripCells[i]:SetPoint("BOTTOMLEFT", strip, "BOTTOMLEFT", (i - 1) * size, 0)
	end
end

local function refreshStrip()
	paintStrip()
	arm()
	strip:SetShown(not not (ns.Get("touch") and ns.Get("beacon")))
end

local function refresh()
	hover = ns.Session() and hoverNow() or false
	bagsOpen, bookOpen = not not bagShown(), bookRight() > 0
	paint()
	beacon:SetShown(not not (ns.Get("touch") and ns.Get("beacon")))
	sampler:SetShown(ns.Session())
	refreshStrip()
end

-- UIHOVER changes with the mouse, not with an event, and bags are read rather than hooked (an addon OnShow handler on a
-- Blizzard frame taints the handlers after it): sample both while the touch session is live.
sampler = CreateFrame("Frame", nil, UIParent)
local elapsed = 0
sampler:SetScript("OnUpdate", function(_, dt)
	elapsed = elapsed + dt
	if elapsed < HOVER_TICK then return end

	elapsed = 0
	if hoverNow() ~= hover or bagShown() ~= bagsOpen or (bookRight() > 0) ~= bookOpen then refresh() end
end)

local function raise(kind)
	alertFlip, alertKind = not alertFlip, kind
	refresh()
end

function ns.BeaconPress()
	pressFlip = not pressFlip
	refresh()
end

function ns.BeaconError()
	errorFlip = not errorFlip
	refresh()
end

function ns.BeaconBits()
	local bits = encode()
	local out = {}
	for n = 0, PAYLOAD - 1 do out[n + 1] = bits[n] end

	return table.concat(out)
end

ns.BeaconV2 = { Cells = frameCells, Payload = payload }
-- ForeverGo_Touch hooks chat, Blizzard's Edit Mode and the hub with this and sets ns.beaconHooked. The core hooks nothing.
ns.BeaconRefresh = refresh

-- Without those hooks (controller mode) typing (bit 3, the Android keyboard on chat) and Blizzard's Edit Mode (bit 4) are polled:
-- reads only, a few times a second.
local POLL_TICK = 0.2
local poller = CreateFrame("Frame")
local polled, typed, edited = 0, false, false
poller:SetScript("OnUpdate", function(_, dt)
	if ns.beaconHooked then return end

	polled = polled + dt
	if polled < POLL_TICK then return end

	polled = 0
	local nowTyping, nowEdit = typing(), editOpen()
	if nowTyping == typed and nowEdit == edited then return end

	typed, edited = nowTyping, nowEdit
	refresh()
end)

ns.Listen("PLAYER_LOGIN", function()
	layout()
	stripLayout()
	refresh()
end)

ns.Listen("FWT_ENABLED", refresh)
ns.Listen("FWT_DOCK_CHANGED", refresh)
ns.Listen("FWT_SETTING", refresh)
ns.Listen("FWT_SCREEN", function() layout(); stripLayout(); refresh() end)
ns.Listen("FWT_EDIT", function(on) addonEdit = not not on; refresh() end)
ns.Listen("CURSOR_CHANGED", refresh)
ns.Listen("PLAYER_SOFT_INTERACT_CHANGED", refresh)
ns.Listen("FWT_CONTEXT", refresh)
ns.Listen("INPUT_DEVICE_INTERFACE_TRANSITION", refresh)
ns.Listen("GAME_PAD_CONNECTED", refresh)
ns.Listen("GAME_PAD_DISCONNECTED", refresh)
for event, kind in pairs(ALERT_KIND) do ns.Listen(event, function() raise(kind) end) end
-- Blizzard shows its movie frames on these same events, maybe after us: the strip's own tick reads them from the next frame.
for _, event in ipairs({ "PLAY_MOVIE", "CINEMATIC_START", "STOP_MOVIE", "CINEMATIC_STOP" }) do
	ns.Listen(event, function()
		watching, watchElapsed = true, HOVER_TICK
		refreshStrip()
	end)
end
