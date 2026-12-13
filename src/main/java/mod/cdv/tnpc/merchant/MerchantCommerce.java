package mod.cdv.tnpc.merchant;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mod.cdv.tnpc.companion.MerchantHomes;
import mod.cdv.tnpc.dialogue.NpcConversations;
import mod.cdv.tnpc.entity.AutoGunOperator;
import mod.cdv.tnpc.inventory.CommerceSettings;
import mod.cdv.tnpc.inventory.InventoryExchange;
import mod.cdv.tnpc.inventory.NpcGenericTrades;
import mod.cdv.tnpc.inventory.NpcInventoryConfig;
import mod.cdv.tnpc.offline.OfflineLoot;
import mod.cdv.tnpc.quest.NpcQuests;
import mod.cdv.tnpc.reputation.ReputationConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public final class MerchantCommerce {
    private static final String RESTOCK_DAY = "tnpcMerchantRestockDay";
    private static final String XP_REMAINDER = "tnpcMerchantXpRemainder";
    private static final int MARKET_INTERVAL = 100;
    private static final double MARKET_RADIUS = 6.0;

    private MerchantCommerce() {}

    public static boolean canSell(AutoGunOperator npc) {
        return MerchantConfig.isMerchant(npc) || NpcInventoryConfig.forLoadout(npc.getTemplateId()).canTrade();
    }

    public static void tick(AutoGunOperator npc, ServerLevel level, MerchantConfig.Profile profile) {
        if (!npc.isAlive() || npc.isNoAi()) return;
        int interval = Math.floorMod((long) npc.tickCount + npc.getUUID().hashCode(), MARKET_INTERVAL);
        if (interval % 20 != 0) return;
        long day = Math.floorDiv(level.getServer().overworld().getDayTime(), 24_000L);
        var tag = npc.getPersistentData();
        if ((!tag.contains(RESTOCK_DAY) || day > tag.getLong(RESTOCK_DAY))
            && restock(npc, level, profile.restock())) tag.putLong(RESTOCK_DAY, day);
        if (interval == 0 && available(npc) && !MerchantHomes.isEscorting(npc)) sellToNpc(npc, level);
    }

    private static boolean restock(AutoGunOperator npc, ServerLevel level, MerchantConfig.Restock restock) {
        var shop = MerchantHomes.shop(npc, level);
        if (shop != null && !level.hasChunkAt(shop)) return false;
        var origin = shop == null ? npc.blockPosition() : shop;
        var biome = level.getBiome(origin).unwrapKey().map(ResourceKey::location).orElse(null);
        var cargo = npc.getNpcInventory();
        var policy = NpcInventoryConfig.forLoadout(npc.getTemplateId());
        Set<Item> currencyItems = new HashSet<>();
        for (var currency : NpcInventoryConfig.currencies()) currencyItems.add(item(currency.item()));
        var stock = new LinkedHashMap<Item, Long>();
        for (var stack : cargo.cargoSnapshot()) stock.merge(stack.getItem(), (long) stack.getCount(), Long::sum);
        int rolls = restock.rolls(NpcQuests.level(npc));
        for (int roll = 0; roll < rolls; roll++) {
            for (var goods : OfflineLoot.regionalLoot(biome, npc.getRandom().nextLong())) {
                if (currencyItems.contains(goods.getItem()) || policy.protectedItem(goods)) continue;
                long count = stock.getOrDefault(goods.getItem(), 0L);
                int quantity = quantityToRestock(goods, restock, count);
                if (quantity == 0) continue;
                int inserted = cargo.insert(goods.copyWithCount(quantity));
                stock.put(goods.getItem(), count + inserted);
            }
        }
        return true;
    }

    static int quantityToRestock(ItemStack goods, MerchantConfig.Restock restock, long count) {
        return (int) Math.clamp((long) restock.target(goods.getItem()) - count, 0, goods.getCount());
    }

    private static boolean available(AutoGunOperator npc) {
        return npc.isAlive() && !npc.isNoAi() && npc.getTarget() == null && !npc.isOnFire()
            && !npc.isOnAlert() && NpcConversations.partner(npc) == null;
    }

    private static void sellToNpc(AutoGunOperator seller, ServerLevel level) {
        var stock = seller.getNpcInventory().cargoSnapshot();
        if (stock.isEmpty()) return;
        var sellerPolicy = NpcInventoryConfig.forLoadout(seller.getTemplateId());
        var currencies = NpcInventoryConfig.currencies();
        int threshold = ReputationConfig.settings().tradeMinimum();
        var buyers = level.getEntitiesOfClass(AutoGunOperator.class, seller.getBoundingBox().inflate(MARKET_RADIUS),
            buyer -> buyer != seller && !MerchantConfig.isMerchant(buyer) && available(buyer)
                && seller.distanceToSqr(buyer) <= MARKET_RADIUS * MARKET_RADIUS
                && seller.relationTo(buyer) >= threshold && !seller.isOpposedTo(buyer) && !buyer.isOpposedTo(seller));
        buyers.sort(Comparator.comparingDouble(seller::distanceToSqr));
        for (var buyer : buyers) {
            if (!seller.getSensing().hasLineOfSight(buyer)) continue;
            if (sellOne(seller, buyer, stock, sellerPolicy, currencies)) return;
        }
    }

    private static boolean sellOne(AutoGunOperator seller, AutoGunOperator buyer, List<ItemStack> stock,
                                   NpcInventoryConfig.Profile sellerPolicy, List<CommerceSettings.Currency> currencies) {
        var buyerInventory = buyer.getNpcInventory();
        var buyerPolicy = NpcInventoryConfig.forLoadout(buyer.getTemplateId());
        var buyerSlots = new ArrayList<>(buyerInventory.cargoSnapshot());
        if (buyerSlots.isEmpty()) return false;
        while (buyerSlots.size() < buyerPolicy.maxCargoSlots()) buyerSlots.add(ItemStack.EMPTY);
        var shop = quotes(seller, sellerPolicy, currencies, stock, seller.relationTo(buyer));
        var quotes = shop.quotes().stream().filter(q -> buyerPolicy.interested(q.prototype()))
            .sorted(Comparator.comparingDouble((NpcGenericTrades.Quote q) -> buyerPolicy.interest(q.prototype())).reversed()).toList();

        for (var quote : quotes) {
            Map<Item, Integer> cost = new LinkedHashMap<>();
            quote.payment().counts().forEach((id, count) -> cost.put(item(id), count));
            var plan = InventoryExchange.exact(buyerSlots, stock, cost, quote.prototype(), 1,
                Math.max(sellerPolicy.maxCargoSlots(), stock.size()), stack -> !sellerPolicy.protectedItem(stack));
            if (plan == null || !buyerInventory.canReplaceCargo(plan.player())
                || !seller.getNpcInventory().canReplaceCargo(plan.npc())) continue;
            seller.getNpcInventory().replaceCargo(plan.npc());
            buyerInventory.replaceCargo(plan.player());
            recordSale(seller, quote.payment().value());
            return true;
        }
        return false;
    }

    public static NpcGenericTrades.Shop quotes(AutoGunOperator seller, NpcInventoryConfig.Profile policy,
                                               List<CommerceSettings.Currency> currencies, List<ItemStack> stock,
                                               long reputation) {
        var merchant = MerchantConfig.forNpc(seller);
        if (merchant == null) return NpcGenericTrades.create(policy, currencies, stock, reputation);
        return NpcGenericTrades.create(policy, currencies, stock, reputation,
            stack -> merchant.prices().price(stack.getItem(), policy.basePrice(stack).orElse(0)));
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
    }

    public static void recordSale(AutoGunOperator npc, long receivedValue) {
        var profile = MerchantConfig.forNpc(npc);
        if (profile == null || receivedValue <= 0 || profile.xpPerCurrencyUnit().signum() == 0) return;
        var tag = npc.getPersistentData();
        var previous = tag.getString(XP_REMAINDER);
        SaleXp xp = saleXp(profile.xpPerCurrencyUnit(), receivedValue, previous.isEmpty() ? BigDecimal.ZERO : new BigDecimal(previous));
        tag.putString(XP_REMAINDER, xp.remainder().toPlainString());
        if (xp.whole() != 0) NpcQuests.addXp(npc, xp.whole());
    }

    record SaleXp(long whole, BigDecimal remainder) {}

    static SaleXp saleXp(BigDecimal rate, long receivedValue, BigDecimal remainder) {
        var parts = rate.multiply(BigDecimal.valueOf(receivedValue)).add(remainder).divideAndRemainder(BigDecimal.ONE);
        return new SaleXp(parts[0].min(BigDecimal.valueOf(Long.MAX_VALUE)).longValueExact(), parts[1]);
    }
}
