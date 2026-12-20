package dev.villagernews.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.VillagerNews;
import dev.villagernews.addon.AddonData;
import dev.villagernews.block.AddonBlock;
import dev.villagernews.block.AddonBlocks;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;

/**
 * Registers the add-on's items (read from the imported behavior pack) and a creative tab
 * laid out like the add-on's own catalog. Item ids are {@code villagernews:<add-on id>}.
 *
 * <p>For now these are plain items with the add-on's stack size, food, rarity and head slot;
 * their special uses (handbook, presents, cosmetics) come later.
 */
public final class AddonItems {
    private AddonItems() {}

    private static final Map<String, Item> ITEMS = new LinkedHashMap<>();

    public static Item get(String addonId) {
        return ITEMS.get(path(addonId));
    }

    public static void register(AddonData data) {
        Records.load(data.records());
        for (Map.Entry<String, JsonElement> e : data.items().entrySet()) {
            String path = path(e.getKey());
            if (path == null || ITEMS.containsKey(path)) continue;
            JsonObject components = e.getValue().getAsJsonObject().getAsJsonObject("components");
            ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, VillagerNews.id(path));
            Item item = Registry.register(BuiltInRegistries.ITEM, key, create(key, components));
            ITEMS.put(path, item);
        }
        if (ITEMS.isEmpty()) return;

        List<Item> order = catalogOrder(data);
        Item icon = ITEMS.getOrDefault("kfjmlk", order.isEmpty() ? ITEMS.values().iterator().next() : order.getFirst());
        CreativeModeTab tab = FabricCreativeModeTab.builder()
                .title(Component.translatable("itemGroup.villagernews"))
                .icon(() -> new ItemStack(icon))
                .displayItems((params, output) -> order.forEach(output::accept))
                .build();
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, VillagerNews.id("villagernews"), tab);
    }

    /** A block item for {@code minecraft:block_placer} items whose block was imported, else a plain item. */
    private static Item create(ResourceKey<Item> key, JsonObject components) {
        Item.Properties props = properties(key, components);
        if (components != null && components.has("minecraft:record")) {
            props.jukeboxPlayable(ResourceKey.create(Registries.JUKEBOX_SONG, key.identifier()));
        }
        JsonObject placer = components == null ? null : components.getAsJsonObject("minecraft:block_placer");
        if (placer != null && placer.has("block")) {
            AddonBlock block = AddonBlocks.get(placer.get("block").getAsString());
            if (block != null) {
                BlockItem item = new BlockItem(block, props);
                item.registerBlocks(Item.BY_BLOCK, item);
                return item;
            }
        }
        return new Item(props);
    }

    private static Item.Properties properties(ResourceKey<Item> key, JsonObject c) {
        Item.Properties p = new Item.Properties().setId(key);
        if (c == null) return p;
        if (c.has("minecraft:max_stack_size")) {
            JsonElement s = c.get("minecraft:max_stack_size");
            int size = s.isJsonObject() ? s.getAsJsonObject().get("value").getAsInt() : s.getAsInt();
            p.stacksTo(Math.clamp(size, 1, 99));
        }
        if (c.has("minecraft:rarity")) {
            switch (c.get("minecraft:rarity").getAsString()) {
                case "uncommon" -> p.rarity(Rarity.UNCOMMON);
                case "rare" -> p.rarity(Rarity.RARE);
                case "epic" -> p.rarity(Rarity.EPIC);
                default -> { }
            }
        }
        if (c.has("minecraft:wearable")) {
            String slot = c.getAsJsonObject("minecraft:wearable").get("slot").getAsString();
            if (slot.endsWith("head")) p.equippable(EquipmentSlot.HEAD);
            else if (slot.endsWith("chest")) p.equippable(EquipmentSlot.CHEST);
            else if (slot.endsWith("legs")) p.equippable(EquipmentSlot.LEGS);
            else if (slot.endsWith("feet")) p.equippable(EquipmentSlot.FEET);
        }
        // Bedrock marks "hold to use" items as food with a huge use time; only real food is edible here.
        if (c.has("minecraft:food")) {
            JsonObject food = c.getAsJsonObject("minecraft:food");
            double useTime = c.has("minecraft:use_modifiers")
                    ? c.getAsJsonObject("minecraft:use_modifiers").get("use_duration").getAsDouble() : 1.6;
            if (useTime < 100 && food.has("nutrition")) {
                FoodProperties.Builder b = new FoodProperties.Builder()
                        .nutrition(food.get("nutrition").getAsInt())
                        .saturationModifier(food.has("saturation_modifier") ? food.get("saturation_modifier").getAsFloat() : 0);
                if (food.has("can_always_eat") && food.get("can_always_eat").getAsBoolean()) b.alwaysEdible();
                p.food(b.build());
            }
        }
        return p;
    }

    /** Items in the add-on's catalog order, then any others it lists in a menu category. */
    private static List<Item> catalogOrder(AddonData data) {
        List<Item> out = new ArrayList<>();
        JsonObject cat = data.catalog().getAsJsonObject("minecraft:crafting_items_catalog");
        if (cat != null && cat.has("categories")) {
            for (JsonElement category : cat.getAsJsonArray("categories")) {
                for (JsonElement group : category.getAsJsonObject().getAsJsonArray("groups")) {
                    for (JsonElement id : group.getAsJsonObject().getAsJsonArray("items")) {
                        Item item = get(id.getAsString());
                        if (item != null && !out.contains(item)) out.add(item);
                    }
                }
            }
        }
        for (Map.Entry<String, JsonElement> e : data.items().entrySet()) {
            JsonObject menu = e.getValue().getAsJsonObject().getAsJsonObject("description").getAsJsonObject("menu_category");
            if (menu == null || "none".equalsIgnoreCase(menu.get("category").getAsString())) continue;
            Item item = get(e.getKey());
            if (item != null && !out.contains(item)) out.add(item);
        }
        return out;
    }

    private static String path(String addonId) {
        String p = addonId.substring(addonId.indexOf(':') + 1).toLowerCase(Locale.ROOT);
        return p.matches("[a-z0-9_./-]+") ? p : null;
    }
}
