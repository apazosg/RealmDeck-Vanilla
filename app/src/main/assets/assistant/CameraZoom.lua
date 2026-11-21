local _, addon = ...
local zoom = addon.cameraZoom
local frame = CreateFrame("Frame")
frame:RegisterEvent("PLAYER_ENTERING_WORLD")
frame:SetScript("OnEvent", function()
  SetCVar("cameraDistanceMaxZoomFactor", tostring(math.max(zoom, 1)))
  C_Timer.After(1, function()
    if zoom >= 1 then
      CameraZoomOut(50)
    else
      -- 1x corresponds to 15 zoom units; closer starts don't lower the game's cap below 1x.
      local delta = 15 * zoom - GetCameraZoom()
      if delta > 0 then
        CameraZoomOut(delta)
      elseif delta < 0 then
        CameraZoomIn(-delta)
      end
    end
  end)
end)
