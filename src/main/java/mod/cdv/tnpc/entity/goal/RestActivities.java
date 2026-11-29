package mod.cdv.tnpc.entity.goal;

import mod.cdv.tnpc.data.NpcBehaviorConfig.RestConversationSettings;
import mod.cdv.tnpc.data.NpcBehaviorConfig.RestMaintenanceSettings;
import mod.cdv.tnpc.entity.AutoGunOperator;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;

/** Activities run only after the NPC has arrived at its resting spot. */
final class RestActivities {
    private static final int CONVERSATION_LINE_TICKS = 40;
    private final AutoGunOperator npc;
    private long nextResourceCheck;
    private boolean restReload;
    private ItemStack food = ItemStack.EMPTY;
    private long foodFinishesAt;
    private long nextBite;
    private AutoGunOperator conversationPartner;
    private long nextLine;

    RestActivities(AutoGunOperator npc) {
        this.npc = npc;
    }

    void begin(long now) {
        nextResourceCheck = now + npc.getRandom().nextInt(8, 21);
    }

    boolean startedReload() {
        return restReload;
    }

    void maintenance(ServerLevel level, long now, long restUntil, RestMaintenanceSettings settings) {
        if (!food.isEmpty()) {
            if (!settings.eatFood()) {
                clearFood();
            } else if (now >= foodFinishesAt) {
                var nutrition = food.getFoodProperties(npc);
                if (nutrition != null && npc.getNpcInventory().eatOne(food)) {
                    float healing = (float) Math.min(npc.getMaxHealth(), nutrition.nutrition() * settings.nutritionHealingMultiplier());
                    if (healing > 0) npc.heal(healing);
                }
                clearFood();
            } else if (now >= nextBite) {
                bite(level);
                nextBite = now + 4;
            }
            return;
        }

        if (npc.getDataHolder().reloadStateType.isReloading()) return;
        restReload = false;
        if (now < nextResourceCheck) return;
        nextResourceCheck = now + settings.checkIntervalTicks();

        if (settings.reloadWeapons() && npc.reloadForRest()) {
            restReload = true;
            return;
        }
        if (!settings.eatFood() || (npc.getHealth() >= npc.getMaxHealth()
            && npc.getRandom().nextDouble() >= settings.eatAtFullHealthChance())) return;

        ItemStack selected = npc.getNpcInventory().findFoodForRest();
        if (selected.isEmpty()) return;
        int duration = selected.getUseDuration(npc);
        if (duration <= 0 || now + duration >= restUntil) return;
        food = selected;
        foodFinishesAt = now + duration;
        nextBite = now + Math.min(8, duration / 2);
        npc.setRestFood(food);
    }

    void converse(ServerLevel level, AutoGunOperator partner, long now, RestConversationSettings settings) {
        if (partner == null || !settings.enabled()) {
            conversationPartner = null;
            return;
        }
        if (conversationPartner != partner) {
            conversationPartner = partner;
            nextLine = now + nextLineDelay(settings);
            return;
        }
        if (now < nextLine || !food.isEmpty() || restReload) return;
        nextLine = now + nextLineDelay(settings);
        if (!npc.getSensing().hasLineOfSight(partner)
            || !npc.beginRestConversation(partner, now + CONVERSATION_LINE_TICKS)) return;

        var random = npc.getRandom();
        var voice = SoundEvents.VILLAGER_AMBIENT;
        if (random.nextDouble() < settings.particleChance()) {
            boolean pleased = random.nextBoolean();
            voice = pleased ? SoundEvents.VILLAGER_YES : SoundEvents.VILLAGER_NO;
            var particle = pleased ? ParticleTypes.HAPPY_VILLAGER : ParticleTypes.ANGRY_VILLAGER;
            level.sendParticles(particle, npc.getX(), npc.getY() + npc.getBbHeight() + 0.2, npc.getZ(),
                1, 0.1, 0.05, 0.1, 0);
        }
        npc.playSound(voice, 0.45F, 0.9F + 0.2F * random.nextFloat());
    }

    private int nextLineDelay(RestConversationSettings settings) {
        return npc.getRandom().nextInt(settings.minIntervalTicks(), settings.maxIntervalTicks() + 1);
    }

    private void bite(ServerLevel level) {
        var mouth = npc.getEyePosition().add(npc.getViewVector(1.0F).scale(0.35)).add(0, npc.isSittingAtRest() ? -0.8 : -0.2, 0);
        level.sendParticles(new ItemParticleOption(ParticleTypes.ITEM, food), mouth.x, mouth.y, mouth.z,
            5, 0.08, 0.06, 0.08, 0.04);
        npc.playSound(npc.getEatingSound(food), 0.5F, 0.9F + npc.getRandom().nextFloat() * 0.2F);
    }

    private void clearFood() {
        if (food.isEmpty()) return;
        food = ItemStack.EMPTY;
        npc.setRestFood(ItemStack.EMPTY);
    }

    void stop() {
        clearFood();
        restReload = false;
        conversationPartner = null;
    }
}
