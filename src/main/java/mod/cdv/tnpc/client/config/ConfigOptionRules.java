package mod.cdv.tnpc.client.config;

import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import net.minecraft.world.entity.player.Inventory;
import org.jetbrains.annotations.Nullable;

final class ConfigOptionRules {
    static final String AI_TYPE = "combatAwareness.combatAiType";
    static final List<String> AI_TYPES = List.of("seeker", "hesitant", "tactical_seeker");

    record NumberRule(boolean integer, double min, double max, boolean exclusiveMin, int decimalPlaces) {
        JsonPrimitive parse(String input) {
            BigDecimal number;
            try {
                number = new BigDecimal(input.strip().replace(',', '.'));
            } catch (NumberFormatException error) {
                throw new InvalidValue(integer ? "whole_number" : "number");
            }

            double value = number.doubleValue();
            if (!Double.isFinite(value)) throw new InvalidValue("number");
            if ((Double.isFinite(min) && number.compareTo(BigDecimal.valueOf(min)) < 0)
                || (Double.isFinite(max) && number.compareTo(BigDecimal.valueOf(max)) > 0)
                || (exclusiveMin && (value == min || number.compareTo(BigDecimal.valueOf(min)) == 0))) {
                if (max == Double.POSITIVE_INFINITY) throw new InvalidValue("minimum", bound(min));
                throw new InvalidValue(exclusiveMin ? "range_open_min" : "range", bound(min), bound(max));
            }

            if (integer) {
                try {
                    return new JsonPrimitive(number.intValueExact());
                } catch (ArithmeticException error) {
                    throw new InvalidValue("whole_number");
                }
            }

            if (decimalPlaces >= 0) {
                number = number.stripTrailingZeros();
                if (number.scale() > decimalPlaces) throw new InvalidValue("precision", decimalPlaces);
                if (number.scale() < 0) number = number.setScale(0);
            }
            return new JsonPrimitive(number);
        }

        private static String bound(double value) {
            return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        }
    }

    static final class InvalidValue extends IllegalArgumentException {
        final String key;
        final Object[] arguments;

        InvalidValue(String key, Object... arguments) {
            this.key = key;
            this.arguments = arguments;
        }
    }

    private ConfigOptionRules() {}

    static JsonPrimitive text(ToggleConfigFiles.Option option, String input, Path directory) {
        if (option.section() == ToggleConfigFiles.Section.DIALOGUE && option.key().equals("genericProfile")) {
            if (!input.matches("[a-z0-9_-]+")) throw new InvalidValue("profile_id");
            Path profile = directory.resolve("tacznpc_dialogues").resolve(input + ".json");
            // The mod creates these two profiles on first world load.
            if (!input.equals("generic") && !input.equals("example_faction") && !Files.isRegularFile(profile)) {
                throw new InvalidValue("profile_missing", input);
            }
        }
        return new JsonPrimitive(input);
    }

    static NumberRule number(ToggleConfigFiles.Section section, List<String> path, JsonPrimitive defaultValue) {
        String key = String.join(".", path);
        NumberRule rule = switch (section) {
            case BEHAVIOR -> behavior(key);
            case INVENTORY -> switch (key) {
                case "defaults.shareChance" -> decimal(0, 1);
                case "defaults.shareCooldownTicks" -> integer(20, 1_728_000);
                case "defaults.maxCargoSlots" -> integer(1, Inventory.INVENTORY_SIZE);
                case "defaults.pickupRetryTicks" -> integer(20, 12_000);
                default -> key.startsWith("defaults.reputationPricePercent.")
                    ? new NumberRule(false, -100, 10_000, true, 4) : null;
            };
            case OFFLINE_ACTIONS -> switch (path.getLast()) {
                case "ticksPerPoint" -> integer(1, 1_728_000);
                case "maxActionsPerTick" -> integer(1, 128);
                case "nearbyNpcLimit" -> integer(1, 64);
                case "populationRadius" -> integer(8, 64);
                case "cost" -> integer(1, 1_000_000);
                case "weight" -> integer(1, 1_000);
                default -> null;
            };
            case REQUESTS -> switch (path.getLast()) {
                case "personalReward", "factionReward" -> integer(0, 1_000_000);
                case "cooldownTicks" -> integer(0, 1_728_000);
                case "minimumReputation" -> integer(-1_000_000_000, 1_000_000_000);
                case "currencyRewardMultiplier" -> new NumberRule(false, 0, 10_000, false, 4);
                default -> null;
            };
            case QUESTS -> switch (path.getLast()) {
                case "checkIntervalTicks" -> integer(20, 12_000);
                case "assignmentRetryTicks" -> integer(20, 72_000);
                case "xpPerLevel" -> integer(1, 1_000_000);
                case "healthPerLevel" -> decimal(0, 100);
                case "maxHealth" -> decimal(1, 1024);
                case "levelZeroMultiplier", "minimumMultiplier" -> decimal(0, 4);
                case "reductionPerLevel" -> decimal(0, 10);
                default -> null;
            };
            case TRAVEL -> switch (key) {
                case "blocksPerPoint" -> positive(4096);
                case "playerExclusionRadius" -> integer(32, 256);
                case "intervalTicks" -> integer(1, 1200);
                case "recordsPerPass", "sitesPerRecord" -> integer(1, 64);
                case "arrivalCooldownTicks" -> integer(20, 1_728_000);
                default -> null;
            };
            case REPUTATION -> switch (key) {
                case "hostileAt" -> integer(-1_000_000_000, -1);
                case "alliedAt", "exposure.durationTicks", "exposure.unseenKillRetentionTicks" -> integer(1, 1_000_000_000);
                case "tradeMinimum", "defaultFactionReputation" -> integer(-1_000_000_000, 1_000_000_000);
                default -> null;
            };
            case DIALOGUE -> switch (key) {
                case "maxDistance" -> decimal(1, 16);
                case "damageCooldownTicks" -> integer(0, 12_000);
                case "maxDurationTicks" -> integer(20, 72_000);
                default -> null;
            };
            case GREETINGS -> null;
        };
        if (rule != null) return rule;
        return defaultValue.getAsBigDecimal().scale() <= 0
            ? integer(Integer.MIN_VALUE, Integer.MAX_VALUE)
            : decimal(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
    }

    private static @Nullable NumberRule behavior(String key) {
        if (key.startsWith("combat.")) return combat(key);
        return switch (key) {
            case "rest.searchRadius" -> integer(1, 64);
            case "rest.searchIntervalTicks", "rest.minCooldownTicks", "rest.maxCooldownTicks",
                 "rest.travelTimeoutTicks", "perception.alertDurationTicks" -> integer(20, 72_000);
            case "rest.minDurationTicks", "rest.maxDurationTicks", "rest.maintenance.checkIntervalTicks",
                 "rest.conversation.minIntervalTicks", "rest.conversation.maxIntervalTicks",
                 "combatAwareness.tacticalMaxWaitTicks", "combatAwareness.search.lookTicksPerDirection",
                 "combatAwareness.minorRetaliation.locateTicks", "combatAwareness.minorRetaliation.attemptTicks",
                 "combatAwareness.minorRetaliation.swingIntervalTicks" -> integer(1, 72_000);
            case "rest.chance", "rest.maintenance.eatAtFullHealthChance", "rest.conversation.particleChance" -> decimal(0, 1);
            case "rest.speed", "combatAwareness.search.speed", "damageEscape.speed" -> positive(4);
            case "rest.socialRadius" -> decimal(0, 24);
            case "rest.maintenance.nutritionHealingMultiplier", "combatAwareness.minorRetaliation.maxDamage",
                 "combatAwareness.minorRetaliation.oneSwingMaxDamage" -> decimal(0, Double.POSITIVE_INFINITY);
            case "perception.calmRange", "perception.restingRange", "perception.alertRange" -> decimal(1, 128);
            case "perception.allyAlertRadius" -> decimal(0, 48);
            case "combatAwareness.retreatDistance" -> integer(2, 24);
            case "combatAwareness.vision.coneDegrees" -> positive(360);
            case "combatAwareness.vision.suspicionRadius" -> decimal(0, 128);
            case "combatAwareness.search.durationTicks" -> integer(0, 72_000);
            case "combatAwareness.search.radius" -> integer(0, 32);
            case "combatAwareness.allyAlert.secondsPerBlock" -> decimal(0, 60);
            case "damageEscape.durationTicks" -> integer(20, 1200);
            case "damageEscape.searchRadius" -> integer(4, 32);
            case "damageEscape.minDistance" -> decimal(1, 32);
            case "damageEscape.repathIntervalTicks" -> integer(5, 100);
            case "campfire.creationCooldownTicks", "campfires.CampfiresTimeToExtinguish" -> integer(20, 1_728_000);
            case "campfire.buildDurationTicks", "campfire.igniteDurationTicks" -> integer(1, 1200);
            case "campfires.maxResters" -> integer(1, 12);
            case "campfires.minSpacing" -> integer(4, 64);
            default -> null;
        };
    }

    private static @Nullable NumberRule combat(String key) {
        if (key.startsWith("combat.weaponModifiers.")) return decimal(0, 10_000);
        if (key.endsWith(".damagePercent")) return decimal(0, 100);
        String relative = key.replaceFirst("^combat\\.weapons\\.[^.]+\\.", "combat.");
        return switch (relative) {
            case "combat.reactionTimeTicks.min", "combat.reactionTimeTicks.max",
                 "combat.shotIntervalTicks.min", "combat.shotIntervalTicks.max", "combat.targetMemoryTicks" -> integer(0, 1200);
            case "combat.burstShots.min", "combat.burstShots.max" -> integer(1, 128);
            case "combat.burstPauseTicks.min", "combat.burstPauseTicks.max" -> integer(0, 72_000);
            case "combat.aimDistance" -> decimal(0, 256);
            case "combat.baseAimErrorDegrees" -> decimal(0, 5);
            case "combat.friendlyFire.shotCheck.corridorRadius" -> decimal(0, 2);
            case "combat.friendlyFire.shotCheck.retryTicks" -> integer(1, 200);
            case "combat.friendlyFire.damageReduction.nearbyAllies.withinBlocks" -> decimal(0, 64);
            default -> null;
        };
    }

    static @Nullable String unit(List<String> path) {
        String key = path.getLast().toLowerCase(Locale.ROOT);
        if (key.equals("min") || key.equals("max")) key = path.get(path.size() - 2).toLowerCase(Locale.ROOT);
        if (key.endsWith("percent") || path.contains("reputationPricePercent")) return "percent";
        if (key.contains("ticks") || key.equals("campfirestimetoextinguish")) return "ticks";
        if (key.endsWith("degrees")) return "degrees";
        if (key.equals("secondsperblock")) return "seconds_per_block";
        if (key.equals("blocksperpoint")) return "blocks_per_point";
        if (key.endsWith("radius") || key.endsWith("range") || key.endsWith("distance")
            || key.equals("withinblocks") || key.equals("minspacing")) return "blocks";
        if (key.endsWith("multiplier") || key.equals("speed")) return "multiplier";
        return null;
    }

    private static NumberRule integer(int min, int max) {
        return new NumberRule(true, min, max, false, -1);
    }

    private static NumberRule decimal(double min, double max) {
        return new NumberRule(false, min, max, false, -1);
    }

    private static NumberRule positive(double max) {
        return new NumberRule(false, 0, max, true, -1);
    }
}
