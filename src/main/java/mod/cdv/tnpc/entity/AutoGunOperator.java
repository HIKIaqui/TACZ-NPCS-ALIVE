// Reconstructed from TacZ: NPCs 2.1.0 using CFR 0.152. Original author: Corbin Smith.
package mod.cdv.tnpc.entity;

import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ReloadState;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.GunTabType;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.entity.shooter.LivingEntityAim;
import com.tacz.guns.entity.shooter.LivingEntityAmmoCheck;
import com.tacz.guns.entity.shooter.LivingEntityBolt;
import com.tacz.guns.entity.shooter.LivingEntityCrawl;
import com.tacz.guns.entity.shooter.LivingEntityDrawGun;
import com.tacz.guns.entity.shooter.LivingEntityFireSelect;
import com.tacz.guns.entity.shooter.LivingEntityMelee;
import com.tacz.guns.entity.shooter.LivingEntityReload;
import com.tacz.guns.entity.shooter.LivingEntityShoot;
import com.tacz.guns.entity.shooter.LivingEntitySpeedModifier;
import com.tacz.guns.entity.shooter.LivingEntitySprint;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import com.tacz.guns.util.time.GunTime;
import com.tacz.guns.entity.sync.ModSyncedEntityData;
import com.tacz.guns.item.ModernKineticGunItem;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.modifier.AttachmentCacheProperty;
import com.tacz.guns.resource.modifier.AttachmentPropertyManager;
import com.tacz.guns.resource.pojo.data.attachment.MeleeData;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import com.tacz.guns.resource.pojo.data.gun.GunDefaultMeleeData;
import com.tacz.guns.util.AttachmentDataUtils;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import mod.cdv.tnpc.companion.CompanionHomes;
import mod.cdv.tnpc.companion.MerchantHomes;
import mod.cdv.tnpc.companion.MerchantMovementGoal;
import mod.cdv.tnpc.merchant.MerchantCommerce;
import mod.cdv.tnpc.merchant.MerchantConfig;
import mod.cdv.tnpc.companion.ExpeditionDeliveryGoal;
import mod.cdv.tnpc.companion.HomeFarmingGoal;
import mod.cdv.tnpc.companion.HomeLightingGoal;
import mod.cdv.tnpc.data.NPCTemplate;
import mod.cdv.tnpc.data.NpcBehaviorConfig;
import mod.cdv.tnpc.data.NpcBehaviorConfig.CombatAiType;
import mod.cdv.tnpc.data.TemplateDataManager;
import mod.cdv.tnpc.entity.ai.PlayerAlertMemory;
import mod.cdv.tnpc.entity.ai.PlayerTargetVision;
import mod.cdv.tnpc.entity.ai.TacticalCombat;
import mod.cdv.tnpc.entity.goal.AlertAlliesGoal;
import mod.cdv.tnpc.entity.goal.RestAtPoiGoal;
import mod.cdv.tnpc.entity.goal.TacticalMovementGoal;
import mod.cdv.tnpc.entity.goal.AlertEnemiesGoal;
import mod.cdv.tnpc.entity.goal.FireAtNearestTargetGoal;
import mod.cdv.tnpc.entity.goal.InvestigatePlayerAlertGoal;
import mod.cdv.tnpc.entity.goal.MinorRetaliationGoal;
import mod.cdv.tnpc.network.AnimationPacket;
import mod.cdv.tnpc.reputation.FactionExposure;
import mod.cdv.tnpc.reputation.NpcKillReputation;
import mod.cdv.tnpc.reputation.ReputationConfig;
import mod.cdv.tnpc.travel.WalkToTravelDestinationGoal;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal;
import java.util.EnumSet;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSet;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

public class AutoGunOperator
extends PathfinderMob
implements IGunOperator {
    public static final EntityType<AutoGunOperator> NPC_TYPE = EntityType.Builder.of(AutoGunOperator::new, (MobCategory)MobCategory.MISC).sized(0.6f, 1.85f).build("npc");
    public FireAtNearestTargetGoal<AutoGunOperator> fireAtNearestTargetGoal;
    private final mod.cdv.tnpc.entity.ai.DamageEscapeMemory damageEscape = new mod.cdv.tnpc.entity.ai.DamageEscapeMemory();
    private final TacticalCombat tacticalCombat = new TacticalCombat(this);
    public TacticalCombat getTacticalCombat() { return this.tacticalCombat; }

    private final mod.cdv.tnpc.entity.ai.NpcAwareness awareness = new mod.cdv.tnpc.entity.ai.NpcAwareness();
    private final PlayerAlertMemory playerAlert = new PlayerAlertMemory();
    private java.util.UUID lostVisualTargetId;
    private String templateId = "default";
    private boolean templateInitialized;
    private NPCTemplate template;
    private Set<EntityType<?>> hostileTypes;
    private int meleeCooldown;
    private MinorRetaliationGoal minorRetaliation;
    private Player minorHitAttacker;
    private Player minorRetaliationTarget;
    private static final EntityDataAccessor<Optional<java.util.UUID>> COMPANION_OWNER=SynchedEntityData.defineId(AutoGunOperator.class,EntityDataSerializers.OPTIONAL_UUID);
    public java.util.UUID syncedCompanionOwner(){return this.entityData.get(COMPANION_OWNER).orElse(null);}
    public void syncCompanionOwner(java.util.UUID owner){this.entityData.set(COMPANION_OWNER,Optional.ofNullable(owner));}
    private static final EntityDataAccessor<ItemStack> REST_FOOD =
        SynchedEntityData.defineId(AutoGunOperator.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<CompoundTag> SYNCED_SKIN = SynchedEntityData.defineId(AutoGunOperator.class, (EntityDataSerializer)EntityDataSerializers.COMPOUND_TAG);
    private static final EntityDataAccessor<Boolean> RESTING =
        SynchedEntityData.defineId(AutoGunOperator.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> SITTING_AT_REST =
        SynchedEntityData.defineId(AutoGunOperator.class, EntityDataSerializers.BOOLEAN);
    private AutoGunOperator restConversationPartner;
    private long restConversationUntil;
    private final LivingEntity tacz$shooter = this;
    public final ShooterDataHolder tacz$data = new ShooterDataHolder();
    private final LivingEntityDrawGun tacz$draw;
    private final LivingEntityAim tacz$aim;
    private final LivingEntityCrawl tacz$crawl;
    private final LivingEntityAmmoCheck tacz$ammoCheck;
    private final LivingEntityFireSelect tacz$fireSelect;
    private final LivingEntityMelee tacz$melee;
    private final LivingEntityShoot tacz$shoot;
    private final LivingEntityBolt tacz$bolt;
    private final LivingEntityReload tacz$reload;
    private final LivingEntitySpeedModifier tacz$speed;
    private final LivingEntitySprint tacz$sprint;
    private boolean drawn = false;
    private final mod.cdv.tnpc.offline.OfflineActions offlineActions = new mod.cdv.tnpc.offline.OfflineActions();
    public mod.cdv.tnpc.offline.OfflineActions getOfflineActions() { return this.offlineActions; }

    private final mod.cdv.tnpc.inventory.NpcInventory npcInventory = new mod.cdv.tnpc.inventory.NpcInventory(this);
    public mod.cdv.tnpc.inventory.NpcInventory getNpcInventory() { return npcInventory; }

    private final mod.cdv.tnpc.quest.NpcQuestState questState = new mod.cdv.tnpc.quest.NpcQuestState();
    public mod.cdv.tnpc.quest.NpcQuestState getQuestState() { return questState; }

    @Override public boolean removeWhenFarAway(double distance) { return false; }

    public AutoGunOperator(EntityType<? extends PathfinderMob> p_20966_, Level p_20967_) {
        super(p_20966_, p_20967_);
        this.setPathfindingMalus(PathType.WATER, 1.0f);
        this.setPathfindingMalus(PathType.WATER_BORDER, 1.0f);
        this.initialData();
        this.setPersistenceRequired();
        if (p_20967_ instanceof ServerLevel serverLevel) this.offlineActions.initialize(serverLevel);
        this.tacz$draw = new LivingEntityDrawGun(this.tacz$shooter, this.tacz$data);
        this.tacz$aim = new LivingEntityAim(this.tacz$shooter, this.tacz$data);
        this.tacz$crawl = new LivingEntityCrawl(this.tacz$shooter, this.tacz$data);
        this.tacz$ammoCheck = new LivingEntityAmmoCheck(this.tacz$shooter);
        this.tacz$fireSelect = new LivingEntityFireSelect(this.tacz$shooter, this.tacz$data);
        this.tacz$melee = new LivingEntityMelee(this.tacz$shooter, this.tacz$data, this.tacz$draw);
        this.tacz$shoot = new LivingEntityShoot(this.tacz$shooter, this.tacz$data, this.tacz$draw);
        this.tacz$bolt = new LivingEntityBolt(this.tacz$data, this.tacz$shooter, this.tacz$draw, this.tacz$shoot);
        this.tacz$reload = new LivingEntityReload(this.tacz$shooter, this.tacz$data, this.tacz$draw, this.tacz$shoot);
        this.tacz$speed = new LivingEntitySpeedModifier(this.tacz$shooter, this.tacz$data);
        this.tacz$sprint = new LivingEntitySprint(this.tacz$shooter, this.tacz$data);
    }

    public static AutoGunOperator create(Level level) {
        return new AutoGunOperator(NPC_TYPE, level);
    }

    public static AutoGunOperator create(Level level, String templateId) {
        CompoundTag tag = new CompoundTag();
        tag.putString("template", templateId);
        tag.putString("id", "tacznpcs:npc");
        return (AutoGunOperator)(EntityType.create((CompoundTag)tag, (Level)level).orElseThrow());
    }

    public static AttributeSupplier.Builder createAttributes() {
        return AutoGunOperator.createMobAttributes().add(Attributes.MOVEMENT_SPEED, 0.3).add(Attributes.FOLLOW_RANGE, 48.0).add(Attributes.ATTACK_DAMAGE, 1.0);
    }

    @Override
    protected PathNavigation createNavigation(Level level) {
        var navigation = new GroundPathNavigation(this, level);
        navigation.setCanOpenDoors(true);
        return navigation;
    }

    private HomeFarmingGoal homeFarmingGoal;
    private ExpeditionDeliveryGoal expeditionDeliveryGoal;

    public boolean doingHomeWork() {
        return (homeFarmingGoal != null && homeFarmingGoal.working())
            || (expeditionDeliveryGoal != null && expeditionDeliveryGoal.working());
    }

    @Override
    protected void registerGoals() {
        this.fireAtNearestTargetGoal = new FireAtNearestTargetGoal<>(this, 1.0, 8.0f);

        // Movement and look locks belong to ONE selector. Lower numbers win.
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(2, new mod.cdv.tnpc.entity.goal.EscapeUnknownDamageGoal(this));
        this.goalSelector.addGoal(3, new MerchantMovementGoal(this));
        this.goalSelector.addGoal(4, new TacticalMovementGoal(this));
        this.goalSelector.addGoal(4, new AvoidWhileReloadingGoal(this, 12.0f, 1.25));
        this.goalSelector.addGoal(5, this.fireAtNearestTargetGoal);
        this.goalSelector.addGoal(6, new MeleeAttackGoal(this, 1.0, false) {
            @Override
            public boolean canUse() {
                return !fireAtNearestTargetGoal.isHoldingGun() && getTarget()!=null && mod.cdv.tnpc.companion.CompanionCombat.permits(AutoGunOperator.this,getTarget()) && super.canUse();
            }

            @Override
            public boolean canContinueToUse() {
                return !fireAtNearestTargetGoal.isHoldingGun() && getTarget()!=null && mod.cdv.tnpc.companion.CompanionCombat.permits(AutoGunOperator.this,getTarget()) && super.canContinueToUse();
            }

            @Override
            protected boolean canPerformAttack(LivingEntity entity) {
                return !fireAtNearestTargetGoal.isHoldingGun()
                    && tacticalCombat.maySwing(level().getGameTime())
                    && mod.cdv.tnpc.companion.CompanionCombat.permits(AutoGunOperator.this, entity)
                    && super.canPerformAttack(entity);
            }

            @Override
            protected void resetAttackCooldown() {
                super.resetAttackCooldown();
                if (tacticalCombat.active()) tacticalCombat.swungInMelee(level().getGameTime(), getAttackInterval());
            }
        });
        this.goalSelector.addGoal(1, new mod.cdv.tnpc.entity.goal.ConversationGoal(this));
        this.goalSelector.addGoal(3, new mod.cdv.tnpc.companion.CatchUpGoal(this));
        this.minorRetaliation = new MinorRetaliationGoal(this);
        this.goalSelector.addGoal(6, this.minorRetaliation);
        this.goalSelector.addGoal(7, new mod.cdv.tnpc.companion.CompanionGoal(this));
        this.goalSelector.addGoal(8, new InvestigatePlayerAlertGoal(this));
        this.goalSelector.addGoal(8, new WalkToTravelDestinationGoal(this));
        this.goalSelector.addGoal(8, new OpenDoorGoal(this, true) {
            @Override
            public boolean canUse() {
                return super.canUse() && !isOpen();
            }
        });
        this.expeditionDeliveryGoal = new ExpeditionDeliveryGoal(this);
        this.goalSelector.addGoal(8, expeditionDeliveryGoal);
        this.goalSelector.addGoal(8, new HomeLightingGoal(this));
        this.homeFarmingGoal = new HomeFarmingGoal(this);
        this.goalSelector.addGoal(8, homeFarmingGoal);
        this.goalSelector.addGoal(8, new RestAtPoiGoal(this));
        this.goalSelector.addGoal(9, new WaterAvoidingRandomStrollGoal(this, 1.0) {
            @Override
            public boolean canUse() {
                return getTarget() == null && !CompanionHomes.onHomeOrder(AutoGunOperator.this)
                    && !MerchantHomes.holdsPosition(AutoGunOperator.this) && super.canUse();
            }

            @Override
            public boolean canContinueToUse() {
                return getTarget() == null && !CompanionHomes.onHomeOrder(AutoGunOperator.this)
                    && !MerchantHomes.holdsPosition(AutoGunOperator.this) && super.canContinueToUse();
            }

            @Override
            public void start() {
                super.start();
                this.mob.setSprinting(true);
            }

            @Override
            public void stop() {
                super.stop();
                this.mob.setSprinting(false);
            }
        });
        this.goalSelector.addGoal(10, new LookAtPlayerGoal(this, Mob.class, 15.0f));
        // This goal alerts nearby enemies; it does not select our own target.
        this.goalSelector.addGoal(10, new AlertEnemiesGoal(this));

        this.targetSelector.addGoal(1, new HurtByTargetGoal(this) {
            @Override
            public boolean canUse() {
                LivingEntity attacker = this.mob.getLastHurtByMob();
                return attacker != null && attacker != AutoGunOperator.this
                    && !AutoGunOperator.this.isAlliedTo(attacker)
                    && (!(attacker instanceof Player) || AutoGunOperator.this.isOpposedTo(attacker))
                    && mod.cdv.tnpc.companion.CompanionCombat.permits(AutoGunOperator.this, attacker)
                    && super.canUse()
                    && PlayerTargetVision.canAcquire(AutoGunOperator.this, attacker);
            }
            @Override public boolean canContinueToUse() {
                LivingEntity target = this.mob.getTarget();
                return target != null && !AutoGunOperator.this.isAlliedTo(target) && mod.cdv.tnpc.companion.CompanionCombat.permits(AutoGunOperator.this,target) && super.canContinueToUse();
            }
        });
        this.targetSelector.addGoal(2, new mod.cdv.tnpc.entity.goal.PerceptionTargetGoal(this));
        this.targetSelector.addGoal(3, new AlertAlliesGoal(this));
    }

    public double getDetectionRange() {
        return this.awareness.detectionRange(this.level().getGameTime(), this.getTarget() != null,
            this.getAttributeValue(Attributes.FOLLOW_RANGE), mod.cdv.tnpc.data.NpcBehaviorConfig.perceptionFor(this.templateId));
    }

    public boolean isOnAlert() {
        return mod.cdv.tnpc.data.NpcBehaviorConfig.perceptionFor(this.templateId).enabled()
            && this.awareness.isAlert(this.level().getGameTime(), this.getTarget() != null);
    }

    public boolean canBeginRest() {
        return this.awareness.canRest(this.level().getGameTime(), this.getTarget() != null,
            mod.cdv.tnpc.data.NpcBehaviorConfig.perceptionFor(this.templateId));
    }

    public mod.cdv.tnpc.entity.ai.DamageEscapeMemory getDamageEscapeMemory() { return this.damageEscape; }
    public PlayerAlertMemory getPlayerAlert() { return this.playerAlert; }

    public void reactToUnknownDanger(net.minecraft.world.phys.Vec3 incident) {
        var settings = mod.cdv.tnpc.data.NpcBehaviorConfig.damageEscapeFor(this.templateId);
        if (this.level().isClientSide || !this.isAlive() || this.getTarget() != null || !settings.enabled()) return;
        this.damageEscape.remember(incident, this.level().getGameTime(), settings.durationTicks());
        this.becomeAlert();
    }

    public void beginResting() {
        this.awareness.beginRest();
        this.entityData.set(RESTING, true);
    }

    public void endResting() {
        this.awareness.endRest();
        this.entityData.set(RESTING, false);
        setSittingAtRest(false);
        endRestConversation();
    }

    public boolean isSittingAtRest() { return this.entityData.get(SITTING_AT_REST); }

    public void setSittingAtRest(boolean sitting) { this.entityData.set(SITTING_AT_REST, sitting); }

    public boolean isStationaryAtRest() {
        return this.entityData.get(RESTING) && this.isAlive() && this.canBeginRest() && !this.isAggressive()
            && !this.isOnFire() && this.onGround() && this.getNavigation().isDone()
            && this.getDeltaMovement().horizontalDistanceSqr() < 0.0025;
    }

    public boolean canTalkAtRest() {
        return isStationaryAtRest() && getRestFood().isEmpty() && !this.tacz$data.reloadStateType.isReloading();
    }

    @Nullable
    public AutoGunOperator getRestConversationPartner() {
        AutoGunOperator partner = this.restConversationPartner;
        if (partner != null && (this.level().getGameTime() >= this.restConversationUntil
            || partner.level() != this.level() || !canTalkAtRest() || !partner.canTalkAtRest())) {
            endRestConversation();
            return null;
        }
        return partner;
    }

    public boolean beginRestConversation(AutoGunOperator partner, long until) {
        if (partner == this || partner.level() != this.level() || !canTalkAtRest() || !partner.canTalkAtRest()) return false;
        AutoGunOperator current = getRestConversationPartner();
        AutoGunOperator other = partner.getRestConversationPartner();
        if ((current != null && current != partner) || (other != null && other != this)) return false;
        this.restConversationPartner = partner;
        this.restConversationUntil = until;
        partner.restConversationPartner = this;
        partner.restConversationUntil = until;
        setSittingAtRest(false);
        partner.setSittingAtRest(false);
        return true;
    }

    private void endRestConversation() {
        AutoGunOperator partner = this.restConversationPartner;
        this.restConversationPartner = null;
        if (partner != null && partner.restConversationPartner == this) partner.restConversationPartner = null;
    }

    public ItemStack getRestFood() { return this.entityData.get(REST_FOOD); }
    public void setRestFood(ItemStack stack) { this.entityData.set(REST_FOOD, stack); }

    public ItemStack getDisplayedHandItem(InteractionHand hand) {
        if (!this.entityData.get(RESTING)) return this.getItemInHand(hand);
        if (hand == InteractionHand.OFF_HAND) return this.getRestFood();
        ItemStack weapon = this.getMainHandItem();
        return weapon.getItem() instanceof ModernKineticGunItem && this.getSynReloadState().getStateType().isReloading()
            ? weapon : ItemStack.EMPTY;
    }
    public void becomeAlert() {
        this.becomeAlertFor(this.playerAlertDuration());
    }

    public void becomeAlertFor(int duration) {
        this.awareness.alert(this.level().getGameTime(), duration);
    }

    @Override
    public void setTarget(@javax.annotation.Nullable LivingEntity target) {
        if (target != null && (MerchantHomes.nonCombatEscort(this) || !mod.cdv.tnpc.companion.CompanionCombat.permits(this,target))) return;
        LivingEntity before = this.getTarget();
        super.setTarget(target);
        if (this.getTarget() != before) this.relationshipTargetWasHostile = this.getTarget() != null && this.isOpposedTo(this.getTarget());
        if (!this.level().isClientSide && this.fireAtNearestTargetGoal != null && this.awareness != null && this.getTarget() != before)
            this.fireAtNearestTargetGoal.targetChanged(this.getTarget());
        // Use the actual target: NeoForge can replace/cancel the requested target.
        if (!this.level().isClientSide && this.awareness != null && this.getTarget() != null && this.getTarget() != before) {
            this.becomeAlert();
            LivingEntity tracked = this.getTarget();
            if (PlayerTargetVision.usesVisualTracking(this, tracked)) {
                long now = this.level().getGameTime();
                boolean reacquired = tracked.getUUID().equals(this.lostVisualTargetId)
                    && this.playerAlert.focus(now) != null;
                this.lostVisualTargetId = null;
                this.rememberTargetSighting(tracked, now);
                boolean tactical = NpcBehaviorConfig.combatAwarenessFor(this.templateId).combatAiType() == CombatAiType.TACTICAL_SEEKER;
                if (reacquired || tactical) {
                    PlayerCombatAlerts.reportSighting(this,
                        new PlayerAlertMemory.Notice(tracked.getEyePosition(), now, tracked.position()));
                }
            }
        }
        if (this.getTarget() != null && this.damageEscape != null) this.damageEscape.clear();
    }

    @Override
    public boolean hurt(net.minecraft.world.damagesource.DamageSource source, float amount) {
        var attacker=source.getEntity();
        boolean tolerated=!this.level().isClientSide && attacker instanceof net.minecraft.server.level.ServerPlayer player
            && mod.cdv.tnpc.reputation.ReputationConfig.settings().allied(mod.cdv.tnpc.reputation.ReputationAccess.effective(this,player));
        Player previousMinorHit = this.minorHitAttacker;
        this.minorHitAttacker = null;
        try {
            boolean accepted = super.hurt(source, amount);
            // Vanilla records the revenge target after the damage callbacks.
            if (accepted && this.minorHitAttacker == null && !this.level().isClientSide) {
                if (tolerated && this.getLastHurtByMob() == attacker) this.setLastHurtByMob(null);
                this.becomeAlert();
            }
            return accepted;
        } finally {
            this.minorHitAttacker = previousMinorHit;
        }
    }

    @Override
    public void onDamageTaken(DamageContainer damage) {
        super.onDamageTaken(damage);
        float amount = damage.getNewDamage();
        var source = damage.getSource();
        if (this.level().isClientSide || MerchantHomes.nonCombatEscort(this)
            || !(source.getEntity() instanceof Player player) || amount <= 0) return;
        var retaliation = mod.cdv.tnpc.data.NpcBehaviorConfig.combatAwarenessFor(this.templateId).minorRetaliation();
        if (!this.isAlive() || !retaliation.enabled() || amount > retaliation.maxDamage()
            || (player instanceof ServerPlayer serverPlayer && NpcKillReputation.hasRecentKill(serverPlayer, getFactionId()))) {
            this.minorRetaliation.cancel(player);
            return;
        }

        this.minorHitAttacker = player;
        if (player == this.minorRetaliationTarget) return;

        var origin = DamageEscapeEvents.damageOrigin(source, player);
        var notice = new PlayerAlertMemory.Notice(origin, this.level().getGameTime(), null, getFactionId());
        var look = source.getDirectEntity() == player ? player.getEyePosition() : origin;
        this.minorRetaliation.remember(player, notice, look, amount, retaliation);
    }

    @Override
    public void setLastHurtByMob(@Nullable LivingEntity attacker) {
        if (attacker != null && attacker == this.minorHitAttacker) return;
        super.setLastHurtByMob(attacker);
    }

    public boolean isHandlingMinorHit() { return this.minorHitAttacker != null; }

    public boolean isReturningMinorHit(Player player) { return this.minorRetaliationTarget == player; }

    public void performMinorRetaliation(Player player) {
        this.minorRetaliationTarget = player;
        try {
            this.swing(InteractionHand.MAIN_HAND, true);
            this.doHurtTarget(player);
        } finally {
            this.minorRetaliationTarget = null;
        }
    }

    public String getFactionId() { return relationshipTemplate().faction(); }

    public long relationTo(LivingEntity other) {
        if (other == null || this.template == null) return 0;
        if (other instanceof net.minecraft.server.level.ServerPlayer player)
            return mod.cdv.tnpc.reputation.ReputationData.get(player.server).effective(player.getUUID(), getFactionId(), getUUID());
        if (other instanceof net.minecraft.world.entity.player.Player) return 0; // Authoritative checks run on the server.
        if (other instanceof AutoGunOperator npc)
            return mod.cdv.tnpc.data.NpcRelations.value(this.templateId, this.relationshipTemplate(),
                npc.templateId, npc.relationshipTemplate(), java.util.Set.of());
        return TemplateDataManager.mobRelation(this.relationshipTemplate(), other.getType());
    }
    public boolean isAlliedTo(LivingEntity other) {
        return other != null && (other == this || mod.cdv.tnpc.reputation.ReputationConfig.settings().allied(relationTo(other)));
    }
    public boolean isOpposedTo(LivingEntity other) {
        if (other == null || other == this) return false;
        var settings = ReputationConfig.settings();
        long relation = relationTo(other);
        return isOpposedTo(other, relation, settings);
    }

    private boolean isOpposedTo(LivingEntity other, long relation, ReputationConfig.Settings settings) {
        return settings.hostile(relation) || (other instanceof ServerPlayer player && this.template != null
            && !settings.allied(relation) && FactionExposure.isExposed(player, getFactionId()));
    }

    public NPCTemplate relationshipTemplate() {
        return TemplateDataManager.TEMPLATES.getOrDefault(this.templateId, this.template);
    }

    public static boolean isValidMobCategory(String category) {
        return switch (category.toUpperCase()) {
            case "MONSTER", "CREATURE", "AMBIENT", "AXOLOTLS", "UNDERGROUND_WATER_CREATURE", "WATER_CREATURE", "WATER_AMBIENT", "MISC" -> true;
            default -> false;
        };
    }

    public boolean hasMelee() {
        Item item = this.getMainHandItem().getItem();
        if (!(item instanceof IGun)) {
            return false;
        }
        IGun iGun = (IGun)item;
        ResourceLocation gunId = iGun.getGunId(this.getMainHandItem());
        ResourceLocation muzzleId = iGun.getAttachmentId(this.getMainHandItem(), AttachmentType.MUZZLE);
        MeleeData muzzleMeleeData = this.getMeleeData(muzzleId);
        if (muzzleMeleeData != null) {
            return true;
        }
        ResourceLocation stockId = iGun.getAttachmentId(this.getMainHandItem(), AttachmentType.STOCK);
        MeleeData stockMeleeData = this.getMeleeData(stockId);
        if (stockMeleeData != null) {
            return true;
        }
        Optional index = TimelessAPI.getCommonGunIndex((ResourceLocation)gunId);
        if (index.isPresent()) {
            GunDefaultMeleeData defaultMeleeData = ((CommonGunIndex)index.get()).getGunData().getMeleeData().getDefaultMeleeData();
            return defaultMeleeData != null;
        }
        return false;
    }

    @Nullable
    private MeleeData getMeleeData(ResourceLocation attachmentId) {
        if (DefaultAssets.isEmptyAttachmentId((ResourceLocation)attachmentId)) {
            return null;
        }
        return TimelessAPI.getCommonAttachmentIndex((ResourceLocation)attachmentId).map(index -> index.getData().getMeleeData()).orElse(null);
    }

    @Override
    protected net.minecraft.world.InteractionResult mobInteract(net.minecraft.world.entity.player.Player player, net.minecraft.world.InteractionHand hand) {
        if ((hand == net.minecraft.world.InteractionHand.MAIN_HAND || player.getUUID().equals(mod.cdv.tnpc.companion.Companions.owner(this))) && !player.isShiftKeyDown()) {
            if (this.level().isClientSide) return net.minecraft.world.InteractionResult.SUCCESS;
            if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
                net.minecraft.world.InteractionResult result = mod.cdv.tnpc.dialogue.NpcConversations.interact(this, serverPlayer);
                if (result.consumesAction()) return result;
            }
        }
        return super.mobInteract(player, hand);
    }

    private boolean relationshipTargetWasHostile;
    public void refreshRelationshipTarget() {
        LivingEntity target = getTarget();
        if (target == null) return;
        if (target == this) {
            setTarget(null);
            return;
        }
        var settings = ReputationConfig.settings();
        long relation = relationTo(target);
        if (settings.allied(relation) || (relationshipTargetWasHostile && !isOpposedTo(target, relation, settings))) {
            setTarget(null);
        }
    }
    @Override
    protected void customServerAiStep() {
        refreshRelationshipTarget();
        super.customServerAiStep();
        if (this.fireAtNearestTargetGoal != null) this.fireAtNearestTargetGoal.observeTarget();
    }

    private int playerAlertDuration() {
        return mod.cdv.tnpc.data.NpcBehaviorConfig.perceptionFor(this.templateId).alertDurationTicks();
    }

    private void rememberTargetSighting(LivingEntity target, long now) {
        this.playerAlert.sawPlayer(target.position(), target.getEyeY(), now);
    }

    @Nullable
    private LivingEntity updateVisualTarget(long now, CombatAiType type) {
        LivingEntity target = this.getTarget();
        if (target == null || (type == CombatAiType.SEEKER && !PlayerTargetVision.usesVisualTracking(this, target))) return null;
        if (PlayerTargetVision.valid(this, target) && this.hasLineOfSight(target)) {
            this.rememberTargetSighting(target, now);
            return target;
        }

        // Run before goal selection so movement never uses the live position of a hidden target.
        this.setTarget(null);
        if (this.getTarget() == null) {
            this.getNavigation().stop();
            this.playerAlert.lostPlayer(now, playerAlertDuration());
            this.lostVisualTargetId = target.getUUID();
            this.becomeAlert();
        }
        return null;
    }

    public void tick() {
        if (!this.level().isClientSide) { refreshRelationshipTarget(); mod.cdv.tnpc.companion.Companions.tick(this); }
        if (this.isRemoved()) return;
        if (this.level() instanceof ServerLevel serverLevel) {
            mod.cdv.tnpc.quest.NpcQuests.tick(this, serverLevel);
            MerchantHomes.tick(this, serverLevel);
            var merchant = MerchantConfig.forNpc(this);
            if (merchant != null) MerchantCommerce.tick(this, serverLevel, merchant);
            else this.offlineActions.tick(this, serverLevel);
        }
        if (this.isRemoved()) return;
        if (!this.level().isClientSide && this.isAlive()) {
            long now = this.level().getGameTime();
            this.minorRetaliation.expireUnseenHits(now);
            var type = NpcBehaviorConfig.combatAwarenessFor(this.templateId).combatAiType();
            LivingEntity observed = this.updateVisualTarget(now, type);
            if (type == CombatAiType.TACTICAL_SEEKER || this.tacticalCombat.active()) {
                this.tacticalCombat.tick(observed, now, type);
            }
            PlayerCombatAlerts.tick(this, now);
            if (this.getTarget() != null || this.isOnFire()) this.becomeAlert();
        }
        super.tick();
        this.onTickServerSide();
        if ((this.getTarget() != null || this.meleeCooldown != 0) && this.hasMelee() && (this.getTarget()==null || mod.cdv.tnpc.companion.CompanionCombat.permits(this,this.getTarget()))) {
            if (this.getTarget() != null && this.distanceToSqr((Entity)this.getTarget()) <= 4.0) {
                this.lookAt((Entity)this.getTarget(), 15.0f, 15.0f);
            }
            // Navigation is owned by movement goals, not by an animation cooldown.
            if (this.getMainHandItem().getItem() instanceof ModernKineticGunItem && this.tacz$melee.getMeleeCoolDown() == 0L && this.meleeCooldown == 0 && this.getTarget() != null && this.isWithinMeleeAttackRange(this.getTarget()) && this.getSensing().hasLineOfSight((Entity)this.getTarget())) {
                this.meleeCooldown = this.random.nextInt(15, 25);
                this.fireAtNearestTargetGoal.attackDelay = (int)((double)this.meleeCooldown * 1.3);
                if (this.getSynMeleeCoolDown() == 0L && this.isWithinMeleeAttackRange(this.getTarget())) {
                    this.melee();
                }
            }
            if (this.meleeCooldown != 0) {
                --this.meleeCooldown;
            }
        }
    }

    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(COMPANION_OWNER,Optional.empty());
        builder.define(REST_FOOD, ItemStack.EMPTY);
        CompoundTag tag = new CompoundTag();
        tag.putString("texture", NPCTemplate.DEFAULT_SKIN.texture());
        tag.putBoolean("slim", NPCTemplate.DEFAULT_SKIN.slim());
        builder.define(SYNCED_SKIN, tag);
        builder.define(RESTING, false);
        builder.define(SITTING_AT_REST, false);
    }

    public ResourceLocation getPlayerSkin() {
        return ResourceLocation.parse((String)((CompoundTag)this.entityData.get(SYNCED_SKIN)).getString("texture"));
    }

    public boolean isSlim() {
        return ((CompoundTag)this.entityData.get(SYNCED_SKIN)).getBoolean("slim");
    }

    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        this.offlineActions.save(tag);
        tag.putLong(mod.cdv.tnpc.travel.NpcTravel.EPOCH, this.getPersistentData().getLong(mod.cdv.tnpc.travel.NpcTravel.EPOCH));
        tag.putLong(mod.cdv.tnpc.travel.NpcTravel.ARRIVAL_COOLDOWN, this.getPersistentData().getLong(mod.cdv.tnpc.travel.NpcTravel.ARRIVAL_COOLDOWN));
        this.questState.save(tag);
        this.npcInventory.save(tag, this.registryAccess());
        tag.putLong("tnpcAlertUntil", this.awareness.alertUntil());
        tag.putString("template", this.templateId);
        if (this.templateInitialized) {
            tag.putBoolean("templateInitialized", true);
        }
        tag.put("skin", (Tag)this.entityData.get(SYNCED_SKIN));
        if (this.level() instanceof ServerLevel serverLevel) mod.cdv.tnpc.travel.NpcTravel.saved(this, tag, serverLevel);
    }

    public void readAdditionalSaveData(CompoundTag tag) {
        Level level;
        super.readAdditionalSaveData(tag);
        this.getPersistentData().putLong(mod.cdv.tnpc.travel.NpcTravel.EPOCH, tag.getLong(mod.cdv.tnpc.travel.NpcTravel.EPOCH));
        this.getPersistentData().putLong(mod.cdv.tnpc.travel.NpcTravel.ARRIVAL_COOLDOWN, tag.getLong(mod.cdv.tnpc.travel.NpcTravel.ARRIVAL_COOLDOWN));
        this.npcInventory.load(tag, this.registryAccess());
        if (!this.level().isClientSide) mod.cdv.tnpc.quest.NpcQuests.load(this, tag);
        this.setPersistenceRequired();
        if (this.level() instanceof ServerLevel serverLevel) this.offlineActions.load(tag, serverLevel);
        this.awareness.restore(tag.getLong("tnpcAlertUntil"));
        String templateTag = tag.contains("template") ? tag.getString("template") : "default";
        this.template = TemplateDataManager.TEMPLATES.getOrDefault(templateTag, NPCTemplate.DEFAULT);
        this.templateId = templateTag;
        this.templateInitialized = true;
        if (!(tag.contains("templateInitialized") && tag.getBoolean("templateInitialized") || !((level = this.level()) instanceof ServerLevel))) {
            // Only fresh template initialization receives starting experience. Saved NPCs keep their XP.
            mod.cdv.tnpc.quest.NpcQuests.initializeLevel(this);
            Level level2;
            ServerLevel sv = (ServerLevel)level;
            if (this.template.equipment() != null && (level2 = this.level()) instanceof ServerLevel) {
                ServerLevel svl = (ServerLevel)level2;
                this.equip(this.template.equipment(), new LootParams.Builder(svl).create(LootContextParamSet.builder().build()));
            }
            for (ItemStack itemStack : this.template.randomEquip(sv)) {
                ItemStack equipped = this.equipItemIfPossible(itemStack.copy());
                ItemStack extra = itemStack.copy(); extra.shrink(equipped.getCount());
                this.npcInventory.storeInitial(extra);
            }
            if (!this.template.names().isEmpty()) {
                this.setCustomName((Component)Component.literal((String)this.template.names().get(this.random.nextInt(this.template.names().size()))));
            }
        }
        if (tag.contains("skin")) {
            this.entityData.set(SYNCED_SKIN, tag.getCompound("skin"));
        } else {
            CompoundTag skin = new CompoundTag();
            NPCTemplate.SkinTemplate texture = this.template.texture().get(this.random.nextInt(0, this.template.texture().size()));
            skin.putString("texture", texture.texture());
            skin.putBoolean("slim", texture.slim());
            this.entityData.set(SYNCED_SKIN, skin);
        }
    }

    public int getMaxFallDistance() {
        return 3;
    }

    private boolean wantsEquipment(ItemStack stack) {
        if (!(stack.getItem() instanceof ModernKineticGunItem || stack.getItem() instanceof ArmorItem)) return false;
        var slot = this.getEquipmentSlotForItem(stack);
        return this.canHoldItem(stack) && this.canReplaceCurrentItem(stack, this.getItemBySlot(slot));
    }
    @Override public boolean wantsToPickUp(ItemStack stack) {
        return wantsEquipment(stack) || mod.cdv.tnpc.inventory.NpcInventoryConfig.forLoadout(getTemplateId()).interested(stack);
    }
    @Override public boolean canPickUpLoot() { return true; }
    @Override protected void pickUpItem(net.minecraft.world.entity.item.ItemEntity entity) {
        if (wantsEquipment(entity.getItem())) super.pickUpItem(entity);
        else if (mod.cdv.tnpc.inventory.NpcInventoryConfig.forLoadout(getTemplateId()).interested(entity.getItem())) {
            // Vanilla's nearby-item scan already checks pickup delay and mobGriefing.
            int count=this.npcInventory.collect(entity);
            if(count>0) {
                this.onItemPickup(entity); this.take(entity,count);
                int remaining=entity.getItem().getCount()-count;
                if(remaining==0) entity.discard(); else entity.setItem(entity.getItem().copyWithCount(remaining));
            }
        }
    }
    @Override public ItemStack equipItemIfPossible(ItemStack stack) {
        var slot = this.getEquipmentSlotForItem(stack);
        ItemStack previous = this.getItemBySlot(slot);
        if (stack.isEmpty() || !this.canHoldItem(stack) || !this.canReplaceCurrentItem(stack, previous)) return ItemStack.EMPTY;
        ItemStack equipped = slot.limit(stack.copy());
        if (!previous.isEmpty() && !this.npcInventory.stashEquipment(previous)) return ItemStack.EMPTY;
        this.setItemSlotAndDropWhenKilled(slot, equipped);
        return equipped;
    }
    @Override protected void dropCustomDeathLoot(ServerLevel level, net.minecraft.world.damagesource.DamageSource source, boolean recentlyHit) {
        for (var slot : net.minecraft.world.entity.EquipmentSlot.values()) {
            ItemStack stack = this.getItemBySlot(slot);
            if (!stack.isEmpty()) { this.setItemSlot(slot, ItemStack.EMPTY); this.spawnAtLocation(stack); }
        }
        for (ItemStack stack : this.npcInventory.drainCargo()) this.spawnAtLocation(stack);
        super.dropCustomDeathLoot(level, source, recentlyHit);
    }

    public GunTabType heldGunType() {
        ItemStack stack = this.getMainHandItem();
        if (stack.getItem() instanceof ModernKineticGunItem gun) {
            var index = TimelessAPI.getCommonGunIndex(gun.getGunId(stack));
            if (index.isEmpty()) return GunTabType.PISTOL;
            String type = index.get().getType();
            return switch (type) {
                case "pistol" -> GunTabType.PISTOL;
                case "rifle" -> GunTabType.RIFLE;
                case "sniper" -> GunTabType.SNIPER;
                case "smg" -> GunTabType.SMG;
                case "rpg" -> GunTabType.RPG;
                case "shotgun" -> GunTabType.SHOTGUN;
                case "mg" -> GunTabType.MG;
                default -> throw new IllegalStateException("Unexpected value: " + type);
            };
        }
        return GunTabType.PISTOL;
    }

    @Nullable
    public static GunTabType heldGunType(ItemStack gunStack) {
        Object object = gunStack.getItem();
        if (object instanceof ModernKineticGunItem) {
            ModernKineticGunItem gun = (ModernKineticGunItem)object;
            switch (((CommonGunIndex)TimelessAPI.getCommonGunIndex((ResourceLocation)gun.getGunId(gunStack)).get()).getType()) {
                case "pistol": {
                    return GunTabType.PISTOL;
                }
                case "rifle": {
                    return GunTabType.RIFLE;
                }
                case "sniper": {
                    return GunTabType.SNIPER;
                }
                case "smg": {
                    return GunTabType.SMG;
                }
                case "rpg": {
                    return GunTabType.RPG;
                }
                case "shotgun": {
                    return GunTabType.SHOTGUN;
                }
                case "mg": {
                    return GunTabType.MG;
                }
            }
        }
        return null;
    }

    public String combatGunType() {
        GunTabType type = this.heldGunType();
        return type == null ? "default" : type.name().toLowerCase(java.util.Locale.ROOT);
    }

    public int getStateRangedCooldown() {
        var profile=mod.cdv.tnpc.data.NpcBehaviorConfig.combatFor(this.templateId);
        return profile.modifier(combatGunId()).burstPauseTicks(profile.weapon(combatGunType())
            .burstPauseTicks().sample(this.random::nextInt));
    }

    public int getStateBurst() {
        var profile=mod.cdv.tnpc.data.NpcBehaviorConfig.combatFor(this.templateId);
        return profile.modifier(combatGunId()).burstShots(profile.weapon(combatGunType())
            .burstShots().sample(this.random::nextInt));
    }

    /** TaCZ GunId distinguishes guns sharing the modern_kinetic_gun item. */
    public String combatGunId() {
        var stack=getMainHandItem();
        if(!(stack.getItem() instanceof com.tacz.guns.api.item.IGun gun))return null;
        var id=gun.getGunId(stack);return id==null ? null : id.toString();
    }

    protected void reduceAmmo(ItemStack currentGunItem, ModernKineticGunItem gunitem) {
        Bolt boltType = TimelessAPI.getCommonGunIndex((ResourceLocation)gunitem.getGunId(currentGunItem)).map(index -> index.getGunData().getBolt()).orElse(null);
        if (boltType != null) {
            if (boltType == Bolt.MANUAL_ACTION) {
                gunitem.setBulletInBarrel(currentGunItem, false);
            } else if (boltType == Bolt.CLOSED_BOLT) {
                if (gunitem.getCurrentAmmoCount(currentGunItem) > 0) {
                    gunitem.reduceCurrentAmmoCount(currentGunItem);
                } else {
                    gunitem.setBulletInBarrel(currentGunItem, false);
                }
            } else {
                gunitem.reduceCurrentAmmoCount(currentGunItem);
            }
        }
    }

    public void pauseCompanionCombat() {
        this.setTarget(null);this.getNavigation().stop();this.setAggressive(false);this.aim(false);this.tacz$reload.cancelReload();
    }

    public void refreshOrderedEquipment() {
        this.drawn=false;
        this.updateCacheProperty(null);
        if(this.fireAtNearestTargetGoal!=null) {
            this.fireAtNearestTargetGoal.gunState=mod.cdv.tnpc.entity.goal.FireAtNearestTargetGoal.GunState.EMPTY;
            this.fireAtNearestTargetGoal.targetChanged(null);
        }
    }

    public void draw(Supplier<ItemStack> gunItemSupplier) {
        this.tacz$draw.draw(gunItemSupplier);
        this.drawn = true;
    }

    public void reload() {
        startGunReload();
    }

    public boolean reloadForRest() {
        ItemStack equipped = this.getMainHandItem();
        if (!(equipped.getItem() instanceof ModernKineticGunItem gun) || !this.drawn) return false;
        var index = TimelessAPI.getCommonGunIndex(gun.getGunId(equipped));
        if (index.isEmpty()) return false;
        int capacity = AttachmentDataUtils.getAmmoCountWithAttachment(equipped, index.get().getGunData());
        if (capacity <= 0) return false;
        if (gun.getCurrentAmmoCount(equipped) >= capacity) {
            if (this.fireAtNearestTargetGoal.gunState == FireAtNearestTargetGoal.GunState.EMPTY) {
                this.fireAtNearestTargetGoal.gunState = FireAtNearestTargetGoal.GunState.LOADED;
            }
            return false;
        }
        if (!startGunReload()) return false;
        this.fireAtNearestTargetGoal.gunState = FireAtNearestTargetGoal.GunState.RELOADING;
        return true;
    }

    private boolean startGunReload() {
        if (this.tacz$data.reloadStateType.isReloading()) return false;
        this.tacz$reload.reload();
        if (!this.tacz$data.reloadStateType.isReloading()) return false;
        PacketDistributor.sendToPlayersTrackingEntity(this, new AnimationPacket((byte) 0, this.getId()));
        return true;
    }

    public void aim(boolean isAim) {
        this.tacz$aim.aim(isAim);
    }

    public void crawl(boolean isCrawl) {
        this.tacz$crawl.crawl(isCrawl);
        PacketDistributor.sendToPlayersTrackingEntity((Entity)this, (CustomPacketPayload)new AnimationPacket((byte) 2, this.getId()), (CustomPacketPayload[])new CustomPacketPayload[0]);
    }

    public void updateCacheProperty(AttachmentCacheProperty cacheProperty) {
        this.tacz$data.cacheProperty = cacheProperty;
    }

    @Nullable
    public AttachmentCacheProperty getCacheProperty() {
        return this.tacz$data.cacheProperty;
    }

    public void fireSelect() {
        this.tacz$fireSelect.fireSelect();
    }

    public void zoom() {
        this.tacz$aim.zoom();
    }

    public long getSynShootCoolDown() {
        return (Long)ModSyncedEntityData.SHOOT_COOL_DOWN_KEY.getValue(this.tacz$shooter);
    }

    public long getSynMeleeCoolDown() {
        return (Long)ModSyncedEntityData.MELEE_COOL_DOWN_KEY.getValue(this.tacz$shooter);
    }

    public long getSynDrawCoolDown() {
        return (Long)ModSyncedEntityData.DRAW_COOL_DOWN_KEY.getValue(this.tacz$shooter);
    }

    public boolean getSynIsBolting() {
        return (Boolean)ModSyncedEntityData.IS_BOLTING_KEY.getValue(this.tacz$shooter);
    }

    public ReloadState getSynReloadState() {
        return (ReloadState)ModSyncedEntityData.RELOAD_STATE_KEY.getValue(this.tacz$shooter);
    }

    public float getSynAimingProgress() {
        return ((Float)ModSyncedEntityData.AIMING_PROGRESS_KEY.getValue(this.tacz$shooter)).floatValue();
    }

    public float getSynSprintTime() {
        return ((Float)ModSyncedEntityData.SPRINT_TIME_KEY.getValue(this.tacz$shooter)).floatValue();
    }

    public boolean getSynIsAiming() {
        return (Boolean)ModSyncedEntityData.IS_AIMING_KEY.getValue(this.tacz$shooter);
    }

    public void initialData() {
        this.tacz$data.initialData();
        AttachmentPropertyManager.postChangeEvent((LivingEntity)this.tacz$shooter, (ItemStack)this.tacz$shooter.getMainHandItem());
    }

    public void bolt() {
        this.tacz$bolt.bolt();
    }

    // TaCZ 1.2 also exposes player-driven ammo unloading. NPC AI never requests this action.
    public void unloadAmmo() {}

    public void cancelReload() {
        this.tacz$reload.cancelReload();
    }

    public void melee() {
        this.tacz$melee.melee();
        PacketDistributor.sendToPlayersTrackingEntity((Entity)this, (CustomPacketPayload)new AnimationPacket((byte) 1, this.getId()), (CustomPacketPayload[])new CustomPacketPayload[0]);
    }

    public ShootResult shoot(Supplier<Float> pitch, Supplier<Float> yaw) {
        return this.shoot(pitch, yaw, GunTime.nowMillis() - this.tacz$data.baseTimestamp);
    }

    public ShootResult shoot(Supplier<Float> pitch, Supplier<Float> yaw, long timestamp) {
        return mod.cdv.tnpc.entity.ai.NpcWeaponSpread.shoot(this,
            () -> this.tacz$shoot.shoot(pitch, yaw, timestamp));
    }

    public boolean needCheckAmmo() {
        return false;
    }

    public boolean consumesAmmoOrNot() {
        return this.tacz$ammoCheck.consumesAmmoOrNot();
    }

    public boolean getProcessedSprintStatus(boolean sprint) {
        return this.tacz$sprint.getProcessedSprintStatus(sprint);
    }

    public ShooterDataHolder getDataHolder() {
        return this.tacz$data;
    }

    public boolean nextBulletIsTracer(int tracerCountInterval) {
        ++this.tacz$data.shootCount;
        if (tracerCountInterval == -1) {
            return false;
        }
        return this.tacz$data.shootCount % (tracerCountInterval + 1) == 0;
    }

    private void onTickServerSide() {
        if (!this.level().isClientSide()) {
            Item item = this.getMainHandItem().getItem();
            if (item instanceof ModernKineticGunItem) {
                ModernKineticGunItem gun = (ModernKineticGunItem)item;
                if (!this.drawn) {
                    this.draw(() -> ((AutoGunOperator)this).getMainHandItem());
                }
                ItemStack gunItem = this.getMainHandItem();
                ResourceLocation gunId = gun.getGunId(gunItem);
                IGun iGun = IGun.getIGunOrNull((ItemStack)gunItem);
                var gunIndexOptional = iGun != null ? TimelessAPI.getCommonGunIndex(gunId) : Optional.<CommonGunIndex>empty();
                if (gunIndexOptional.isPresent()) {
                    CommonGunIndex gunIndex = gunIndexOptional.get();
                    GunData gunData = gunIndex.getGunData();
                    AttachmentCacheProperty property = new AttachmentCacheProperty();
                    property.eval(this.getMainHandItem(), gunData);
                    this.updateCacheProperty(property);
                }
            }
            this.bolt();
            ReloadState reloadState = this.tacz$reload.tickReloadState();
            this.tacz$aim.tickAimingProgress();
            this.tacz$aim.tickSprint();
            this.tacz$crawl.tickCrawling();
            this.tacz$bolt.tickBolt();
            this.tacz$melee.scheduleTickMelee();
            this.tacz$speed.updateSpeedModifier();
            this.tacz$shooter.setSprinting(this.getProcessedSprintStatus(this.tacz$shooter.isSprinting()));
            ModSyncedEntityData.SHOOT_COOL_DOWN_KEY.setValue(this.tacz$shooter, this.tacz$shoot.getShootCoolDown());
            ModSyncedEntityData.MELEE_COOL_DOWN_KEY.setValue(this.tacz$shooter, this.tacz$melee.getMeleeCoolDown());
            ModSyncedEntityData.DRAW_COOL_DOWN_KEY.setValue(this.tacz$shooter, this.tacz$draw.getDrawCoolDown());
            ModSyncedEntityData.IS_BOLTING_KEY.setValue(this.tacz$shooter, this.tacz$data.isBolting);
            ModSyncedEntityData.RELOAD_STATE_KEY.setValue(this.tacz$shooter, reloadState);
            ModSyncedEntityData.AIMING_PROGRESS_KEY.setValue(this.tacz$shooter, Float.valueOf(this.tacz$data.aimingProgress));
            ModSyncedEntityData.IS_AIMING_KEY.setValue(this.tacz$shooter, this.tacz$data.isAiming);
            ModSyncedEntityData.SPRINT_TIME_KEY.setValue(this.tacz$shooter, Float.valueOf(this.tacz$data.sprintTimeS));
        }
    }

    public boolean shouldShowName() {
        return false;
    }

    public String getTemplateId() {
        return this.templateId;
    }

    public NPCTemplate getTemplate() {
        return this.template;
    }

    public class AvoidWhileReloadingGoal extends AvoidEntityGoal<LivingEntity> {
        public AvoidWhileReloadingGoal(AutoGunOperator mob, float maxDistance, double speedModifier) {
            // Retreat only from our current threat, never a bystander or an ally.
            super(mob, LivingEntity.class, maxDistance, speedModifier, speedModifier,
                candidate -> candidate == mob.getTarget() && !mob.isAlliedTo(candidate));
            this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
        }

        private boolean shouldRetreat() {
            LivingEntity target = AutoGunOperator.this.getTarget();
            if (target == null || !target.isAlive() || target.isSpectator()
                || !AutoGunOperator.this.canAttack(target) || AutoGunOperator.this.isAlliedTo(target)
                || !AutoGunOperator.this.fireAtNearestTargetGoal.isHoldingGun()) {
                return false;
            }
            boolean reloading = AutoGunOperator.this.getDataHolder().reloadStateType
                != ReloadState.StateType.NOT_RELOADING;
            boolean bolting = AutoGunOperator.this.getSynIsBolting();
            boolean tooClose = AutoGunOperator.this.distanceToSqr(target) <= 4.0
                && !AutoGunOperator.this.hasMelee();
            return reloading || bolting || tooClose;
        }

        @Override
        public boolean canUse() {
            return shouldRetreat() && super.canUse();
        }

        @Override
        public boolean canContinueToUse() {
            return this.toAvoid == AutoGunOperator.this.getTarget()
                && shouldRetreat() && super.canContinueToUse();
        }

        @Override
        public void tick() {
            super.tick();
            if (this.toAvoid != null) {
                AutoGunOperator.this.getLookControl().setLookAt(this.toAvoid, 30.0f, 30.0f);
            }
        }

        @Override
        public void stop() {
            super.stop();
            AutoGunOperator.this.getNavigation().stop();
        }
    }
}
