package com.aetherium.economy.paper;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.ItemStack;

/** Impide gastar monedas como ingredientes de crafteo (un lingote de moneda no es un lingote normal). */
public final class CoinProtectionListener implements Listener {
    private final CoinItems items;
    public CoinProtectionListener(CoinItems items) { this.items = items; }

    private boolean containsCoin(ItemStack[] matrix) {
        for (ItemStack stack : matrix) if (items.isCoin(stack)) return true;
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrepare(PrepareItemCraftEvent event) {
        if (containsCoin(event.getInventory().getMatrix())) event.getInventory().setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (containsCoin(event.getInventory().getMatrix())) event.setCancelled(true);
    }
}
