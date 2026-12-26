-- API bridge for Forever (Interface 16001); loaded only by ForeverGo_Touch.
RealmDeckForeverTouch = true

local actionBar = C_ActionBar
if actionBar then
	if not GetActionTexture and actionBar.GetActionTexture then
		GetActionTexture = function(slot) return actionBar.GetActionTexture(slot) end
	end
	if not GetActionCooldown and actionBar.GetActionCooldown then
		GetActionCooldown = function(slot) return actionBar.GetActionCooldown(slot) end
	end
	if not GetActionCount and actionBar.GetActionCount then
		GetActionCount = function(slot) return actionBar.GetActionCount(slot) end
	end
	if not GetActionBarPage and actionBar.GetActionBarPage then
		GetActionBarPage = function() return actionBar.GetActionBarPage() end
	end
	if not HasAction and actionBar.HasAction then
		HasAction = function(slot) return actionBar.HasAction(slot) end
	end
	if not IsUsableAction and actionBar.IsUsableAction then
		IsUsableAction = function(slot) return actionBar.IsUsableAction(slot) end
	end
end

if not GetInventoryItemTexture and C_Item and C_Item.GetItemIconByID and GetInventoryItemID then
	GetInventoryItemTexture = function(unit, slot)
		local item = GetInventoryItemID(unit, slot)
		if item then return C_Item.GetItemIconByID(item) end
	end
end
