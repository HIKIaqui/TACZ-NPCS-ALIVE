package mod.cdv.tnpc.data;

import java.util.Map;

/** JSON installed for a fresh server. Packaged examples can use different settings. */
public final class DefaultConfigJson {
    private DefaultConfigJson() {}

    public static final String FOLLOWER_HOMES = """
        {
          "minimumFloorBlocks": 25,
          "maximumFloorBlocks": 512
        }
        """;

    public static final String COMBAT = """
        {"reactionTimeTicks":{"min":10,"max":24},"targetMemoryTicks":40,"aimDistance":10,
         "baseAimErrorDegrees":0.6,
         "accuracyByDistance":[{"distance":0,"spreadMultiplier":1},{"distance":15,"spreadMultiplier":1.4},
                              {"distance":35,"spreadMultiplier":2.5},{"distance":60,"spreadMultiplier":4}],
         "shotIntervalTicks":{"min":2,"max":4},"burstShots":{"min":1,"max":2},
         "burstPauseTicks":{"min":18,"max":36},
         "friendlyFire":{"shotCheck":{"enabled":true,"corridorRadius":0.35,"retryTicks":4},
           "damageReduction":{"enabled":true,"allies":{"enabled":true,"damagePercent":50},
             "nearbyAllies":{"enabled":true,"withinBlocks":6,"damagePercent":25},
             "companionGroup":{"enabled":true,"damagePercent":10}}},
         "weaponModifiers":{},
         "weapons":{
           "pistol":{"shotIntervalTicks":{"min":4,"max":8},"burstPauseTicks":{"min":16,"max":32}},
           "smg":{"shotIntervalTicks":{"min":2,"max":4},"burstShots":{"min":1,"max":3},"burstPauseTicks":{"min":20,"max":36}},
           "mg":{"shotIntervalTicks":{"min":2,"max":4},"burstShots":{"min":1,"max":3},"burstPauseTicks":{"min":24,"max":44}},
           "sniper":{"shotIntervalTicks":{"min":0,"max":0},"burstShots":{"min":1,"max":1},"burstPauseTicks":{"min":40,"max":70}},
           "dmr":{"shotIntervalTicks":{"min":2,"max":4},"burstShots":{"min":1,"max":2},"burstPauseTicks":{"min":18,"max":36}},
           "shotgun":{"burstShots":{"min":1,"max":1},"burstPauseTicks":{"min":28,"max":48}},
           "rpg":{"burstShots":{"min":1,"max":1},"burstPauseTicks":{"min":50,"max":90}}
         }}
        """;

    public static final String BEHAVIOR = """
        {
          "rest": {
            "enabled": true,
            "poiTypes": ["minecraft:meeting"],
            "searchRadius": 24,
            "searchIntervalTicks": 100,
            "chance": 0.5,
            "minDurationTicks": 600,
            "maxDurationTicks": 1200,
            "minCooldownTicks": 600,
            "maxCooldownTicks": 1800,
            "travelTimeoutTicks": 200,
            "speed": 1.0,
            "socialRadius": 6.0,
            "maintenance": {
              "checkIntervalTicks": 100,
              "reloadWeapons": true,
              "eatFood": true,
              "eatAtFullHealthChance": 0.02,
              "nutritionHealingMultiplier": 1.0
            },
            "conversation": {
              "enabled": true,
              "minIntervalTicks": 50,
              "maxIntervalTicks": 120,
              "particleChance": 0.2
            }
          },
          "perception": {
            "enabled": true,
            "calmRange": 16.0,
            "restingRange": 6.0,
            "alertRange": 48.0,
            "alertDurationTicks": 600,
            "allyAlertRadius": 12.0
          },
          "combatAwareness": {
            "combatAiType": "seeker",
            "retreatDistance": 10,
            "tacticalMaxWaitTicks": 160,
            "vision": {
              "players": true,
              "followers": true,
              "coneDegrees": 120.0,
              "suspicionRadius": 10.0
            },
            "search": {
              "durationTicks": 200,
              "radius": 6,
              "speed": 1.35,
              "lookTicksPerDirection": 6
            },
            "allyAlert": {
              "secondsPerBlock": 0.3,
              "reportReacquisition": true,
              "transferOnHitKill": true
            },
            "minorRetaliation": {
              "enabled": true,
              "maxDamage": 5.0,
              "oneSwingMaxDamage": 2.5,
              "locateTicks": 100,
              "attemptTicks": 100,
              "swingIntervalTicks": 12
            }
          },
          "damageEscape": {
            "enabled": true,
            "reactToAllies": true,
            "durationTicks": 100,
            "searchRadius": 12,
            "minDistance": 4.0,
            "speed": 1.3,
            "repathIntervalTicks": 20
          },
          "campfire": {
            "useAsRestPoi": true,
            "canCreate": true,
            "canLight": true,
            "creationCooldownTicks": 2400,
            "buildDurationTicks": 60,
            "igniteDurationTicks": 40,
            "requireSky": true
          },
          "campfires": {
            "CampfiresExtinguishAfterTime": true,
            "CampfiresTimeToExtinguish": 6000,
            "maxResters": 4,
            "minSpacing": 12
          },
          "combat": %s,
          "loadouts": {}
        }
        """.formatted(COMBAT);

    public static final String FACTIONS = """
        {
            "players": ["minecraft:player"],
            "villagers": ["minecraft:villager", "minecraft:wandering_trader", "minecraft:iron_golem"],
            "illagers": ["minecraft:pillager", "minecraft:evoker", "minecraft:vindicator", "minecraft:illusioner", "minecraft:ravager", "minecraft:vex"]
        }
        """;

    public static final String LOADOUTS = """
{
  "illagers": {
    "equipment": {
      "table": "tacznpcs:npc/illager",
      "dropChances": {
        "mainhand": 1,
        "head": 0.2,
        "chest": 0.2,
        "legs": 0.2,
        "feet": 0.2
      }
    },
    "skin": [
      {
        "id": "tacznpcs:entity/illager1.png"
      },
      {
        "id": "tacznpcs:entity/illager1.png"
      },
      {
        "id": "tacznpcs:entity/illager1.png"
      },
      {
        "id": "tacznpcs:entity/illager2.png"
      }
    ],
    "faction": "illagers",
    "relations": {
      "illagers": 50,
      "monster": 50,
      "villagers": -100
    }
  },
  "villagers": {
    "equipment": {
      "table": "tacznpcs:npc/villager",
      "dropChances": {
        "mainhand": 1,
        "head": 0.2,
        "chest": 0.2,
        "legs": 0.2,
        "feet": 0.2
      }
    },
    "skin": [
      {
        "id": "tacznpcs:entity/villager2.png"
      },
      {
        "id": "tacznpcs:entity/villager2.png"
      },
      {
        "id": "tacznpcs:entity/villager2.png"
      },
      {
        "id": "tacznpcs:entity/villager1.png"
      }
    ],
    "faction": "villagers",
    "relations": {
      "villagers": 50,
      "illagers": -100,
      "monster": -100
    }
  },
  "builder": {
    "skin": {"id": "tacznpcs:entity/villager1.png"},
    "faction": "villagers",
    "relations": {
      "villagers": 50,
      "illagers": -100,
      "monster": -100
    }
  },
  "merchant": {
    "equipment": {
      "table": "tacznpcs:npc/villager",
      "dropChances": {
        "mainhand": 1,
        "head": 0.2,
        "chest": 0.2,
        "legs": 0.2,
        "feet": 0.2
      }
    },
    "skin": [
      {
        "id": "tacznpcs:entity/villager2.png"
      },
      {
        "id": "tacznpcs:entity/villager2.png"
      },
      {
        "id": "tacznpcs:entity/villager2.png"
      },
      {
        "id": "tacznpcs:entity/villager1.png"
      }
    ],
    "merchantProfile": "armorer",
    "faction": "villagers",
    "relations": {
      "villagers": 50,
      "illagers": -100,
      "monster": -100
    }
  },
  "default": {
    "primary": "%tacz:glock_17",
    "skin": {
      "id": "tacznpcs:entity/default.png"
    },
    "faction": "default",
    "relations": {
      "monster": -100
    }
  }
}
        """;

    public static final String STRUCTURES = """
        {
         "minecraft:pillager_outpost": [
           {
             "entities": [
               "minecraft:pillager"
             ],
             "loadout": "illagers",
             "chance": 0.25
           }
         ],
         "minecraft:mansion": [
           {
             "entities": [
               "minecraft:pillager",
               "minecraft:vindicator"
             ],
             "loadout": "illagers",
             "chance": 0.25
           }
         ],
         "minecraft:village_plains": [
           {
             "entities": [
               "minecraft:villager"
             ],
             "loadout": "villagers",
             "chance": 0.05
           },
           {
             "entities": [
               "minecraft:iron_golem"
             ],
             "loadout": "villagers",
             "chance": 0.5
           }
         ],
         "minecraft:village_taiga": [
           {
             "entities": [
               "minecraft:villager"
             ],
             "loadout": "villagers",
             "chance": 0.05
           },
           {
             "entities": [
               "minecraft:iron_golem"
             ],
             "loadout": "villagers",
             "chance": 0.5
           }
         ],
         "minecraft:village_savanna": [
           {
             "entities": [
               "minecraft:villager"
             ],
             "loadout": "villagers",
             "chance": 0.05
           },
           {
             "entities": [
               "minecraft:iron_golem"
             ],
             "loadout": "villagers",
             "chance": 0.5
           }
         ],
         "minecraft:village_desert": [
           {
             "entities": [
               "minecraft:villager"
             ],
             "loadout": "villagers",
             "chance": 0.05
           },
           {
             "entities": [
               "minecraft:iron_golem"
             ],
             "loadout": "villagers",
             "chance": 0.5
           }
         ]
        }
        """;

    public static final String REPUTATION = """
        {"hostileAt":-50,"alliedAt":50,"tradeMinimum":-49,
         "defaultFactionReputation":0,"factionDefaults":{},
         "exposure":{"durationTicks":24000,"unseenKillRetentionTicks":24000,"resetOnSleep":true}}
        """;

    public static final String TRAVEL = """
        {
          "enabled": false,
          "blocksPerPoint": 32.0,
          "playerExclusionRadius": 64,
          "intervalTicks": 20,
          "recordsPerPass": 4,
          "sitesPerRecord": 8,
          "arrivalCooldownTicks": 1200
        }
        """;

    public static final String REQUESTS = """
        {"defaults":{"enabled":true,"personalReward":5,"factionReward":1,"cooldownTicks":24000,"minimumReputation":-49,"currencyRewardMultiplier":1.5},"loadouts":{}}
        """;

    public static final String OFFLINE_ACTIONS = """
        {
          "ticksPerPoint": 1200,
          "maxActionsPerTick": 16,
          "nearbyNpcLimit": 8,
          "populationRadius": 32,
          "offlineActions": {
            "enabled": true,
            "placeCampfire": { "enabled": true, "cost": 2, "weight": 1 },
            "rest": { "enabled": true, "cost": 1, "weight": 1 },
            "meetAllies": { "enabled": true, "cost": 5, "weight": 1 },
            "loot": { "enabled": true, "cost": 2, "weight": 2 },
            "share": { "enabled": true, "cost": 1, "weight": 1 },
            "move": { "enabled": true, "cost": 1, "weight": 1 }
          },
          "loadouts": {
            "villagers": { "offlineActions": { "share": { "weight": 2 } } },
            "illagers": { "offlineActions": { "loot": { "weight": 2 } } }
          }
        }
        """;

    public static final String DIALOGUE_REPLIES = """
        {
          "defaults": {
            "activity": [],
            "news": [],
            "help": [],
            "follow": []
          },
          "loadouts": {
            "villagers": {
                "activity": ["I'm gathering supplies. We need to keep the village going."]
            },
            "illagers": {
                "activity": ["Keeping watch. That's all you need to know."]
            }
          }
        }
        """;

    public static final String REPUTATION_GREETINGS = """
        {
          "enabled": true,
          "defaults": {
            "villainized": ["After everything you've done? Get out of my sight."],
            "hostile": ["You have a lot of nerve showing up here."],
            "hated": ["Make it quick. I'm not in the mood.", "What do you want this time?"],
            "neutral": [],
            "friendly": ["Good to see you again. Need something?", "Hey, glad you're still in one piece."],
            "allied": [
                "There you are, friend. What can I do for you?",
                "Always good to have you around."
            ],
            "idolized": [
                "For you? I'll always make time.",
                "If anyone can get us through this, it's you."
            ]
          },
          "factions": {},
          "loadouts": {}
        }
        """;

    public static final String DIALOGUE = """
        {
          "enabled": true,
          "maxDistance": 5.0,
          "damageCooldownTicks": 100,
          "maxDurationTicks": 2400,
          "genericProfile": "generic",
          "genericWhenUnmatched": true,
          "rules": [
            {
              "id": "example_faction",
              "enabled": false,
              "priority": 100,
              "profile": "example_faction",
              "genericMode": "append",
              "when": { "type": "tnpc.faction", "id": "replace_with_your_faction_id" }
            }
          ]
        }
        """;

    public static final String DIALOGUE_GENERIC = """
        {
          "title": "Conversation",
          "start": "greeting",
          "nodes": {
            "greeting": {
              "text": "Need something?",
              "choices": [
                { "text": "Any news around here?", "next": "news" },
                { "text": "What are you doing here?", "next": "work" },
                { "text": "Goodbye.", "close": true }
              ]
            },
            "news": {
              "text": "Nothing I can confirm. Keep your eyes open and watch your back.",
              "choices": [ { "text": "Anything else?", "action": "back" }, { "text": "Stay safe.", "close": true } ]
            },
            "work": {
              "text": "Catching my breath. Then I'll see what the road brings.",
              "choices": [ { "text": "Another question.", "action": "back" }, { "text": "See you around.", "close": true } ]
            }
          }
        }
        """;

    public static final String DIALOGUE_EXAMPLE_FACTION = """
        {
          "title": "Conversation",
          "start": "greeting",
          "nodes": {
            "greeting": {
              "text": "You can talk. Just keep your weapon down.",
              "choices": [ { "text": "Tell me about your group.", "next": "faction" }, { "text": "Goodbye.", "close": true } ]
            },
            "faction": {
              "text": "We look after our own. The rest depends on who is asking.",
              "choices": [ { "text": "Another question.", "action": "back" }, { "text": "Understood.", "close": true } ]
            }
          }
        }
        """;

    public static final String INVENTORY = """
        {
          "defaults": {
            "canTrade": true,
            "interests": [],
            "shareItems": true,
            "shareChance": 0.1,
            "shareCooldownTicks": 1200,
            "maxCargoSlots": 15,
            "pickupRetryTicks": 100,
            "reputationPricePercent": {
              "villainized": 100,
              "hostile": 75,
              "hated": 50,
              "neutral": 0,
              "friendly": -5,
              "allied": -10,
              "idolized": -20
            }
          },
          "loadouts": {
            "villagers": {
              "interests": [
                {
                  "item": "minecraft:bread",
                  "weight": 1,
                  "basePrice": 1
                },
                {
                  "item": "minecraft:carrot",
                  "weight": 1,
                  "basePrice": 1
                },
                {
                  "item": "minecraft:apple",
                  "weight": 1,
                  "basePrice": 1
                },
                {
                  "item": "minecraft:emerald",
                  "weight": 1,
                  "basePrice": 1
                },
                {
                  "item": "minecraft:iron_ingot",
                  "weight": 1,
                  "basePrice": 1
                },
                {
                  "item": "minecraft:leather",
                  "weight": 1,
                  "basePrice": 1
                }
              ]
            },
            "illagers": {
              "interests": [
                {
                  "item": "minecraft:bread",
                  "weight": 1,
                  "basePrice": 1
                },
                {
                  "item": "minecraft:iron_ingot",
                  "weight": 1,
                  "basePrice": 1
                },
                {
                  "item": "minecraft:emerald",
                  "weight": 1,
                  "basePrice": 1
                },
                {
                  "item": "tacz:modern_kinetic_gun",
                  "weight": 1,
                  "basePrice": 1
                }
              ]
            }
          },
          "commerce": {
            "currencies": [
              {
                "item": "minecraft:emerald",
                "value": 1
              },
              {
                "item": "minecraft:emerald_block",
                "value": 60
              },
              {
                "item": "minecraft:netherite_block",
                "value": 3600
              }
            ]
          }
        }
        """;

    public static final String QUESTS = """
        {
          "enabled": true,
          "checkIntervalTicks": 100,
          "assignmentRetryTicks": 200,
          "progression": {
            "xpPerLevel": 100,
            "healthPerLevel": 1,
            "maxHealth": 30,
            "aimError": {
              "levelZeroMultiplier": 2,
              "reductionPerLevel": 0.5,
              "minimumMultiplier": 0.35
            },
            "weaponSpread": {
              "levelZeroMultiplier": 1.5,
              "reductionPerLevel": 0.25,
              "minimumMultiplier": 0.6
            }
          },
          "loadouts": {
            "military": {
              "minSpawnLevel": 2
            }
          }
        }
        """;

    public static final String QUEST_FIND_PLAINS = """
        {
          "enabled": true,
          "weight": 1,
          "xp": 25,
          "loadouts": [],
          "excludedLoadouts": [],
          "dimensions": ["minecraft:overworld"],
          "acceptance": {
            "requireOutsideObjective": true,
            "excludedBiomes": [],
            "excludedStructures": [],
            "excludedPoiTypes": []
          },
          "objective": {
            "type": "biome",
            "targets": ["minecraft:plains"],
            "poiRadius": 8,
            "minTravelDistance": 32,
            "excludedBiomes": [],
            "excludedStructures": [],
            "excludedPoiTypes": []
          },
          "dialogues": {
            "default": {
              "activity": ["I'm looking for open plains. I could use a clear view of what's around me."],
              "news": ["I've heard there might be open country nearby. I'm still looking for it."]
            },
            "loadouts": {
              "villagers": {
                "activity": ["I'm looking for some open ground. Maybe a place to settle down someday."]
              },
              "illagers": {
                "activity": ["None of your business."],
                "news": ["If I learn something worth knowing, I'm keeping it to myself."]
              }
            }
          }
        }
        """;

    public static final String QUEST_VISIT_VILLAGE = """
        {
          "enabled": false,
          "weight": 1,
          "xp": 50,
          "dimensions": ["minecraft:overworld"],
          "acceptance": { "requireOutsideObjective": true },
          "objective": {
            "type": "structure",
            "targets": ["minecraft:village_plains", "minecraft:village_desert", "minecraft:village_savanna", "minecraft:village_snowy", "minecraft:village_taiga"],
            "minTravelDistance": 64
          },
          "dialogues": {
            "default": {
              "activity": ["I'm looking for a settlement. Somewhere to trade and get some rest."],
              "news": ["A settlement would be a better place to ask. That's where I'm hoping to go."]
            },
            "loadouts": {
              "illagers": { "activity": ["I'm checking which settlements are still occupied."] }
            }
          }
        }
        """;

    public static final String QUEST_VISIT_MEETING_POINT = """
        {
          "enabled": false,
          "weight": 1,
          "xp": 10,
          "dimensions": ["minecraft:overworld"],
          "acceptance": { "requireOutsideObjective": true },
          "objective": {
            "type": "poi",
            "targets": ["minecraft:meeting"],
            "poiRadius": 8,
            "minTravelDistance": 32
          },
          "dialogues": {
            "default": { "activity": ["I'm looking for a gathering place. Maybe someone there knows these parts."] }
          }
        }
        """;

    public static final String LOOT_DEFAULT = """
        {
          "pools": [
            {
              "name": "supplies",
              "chance": 0.8,
              "rolls": { "min": 1, "max": 2 },
              "entries": [
                { "item": "minecraft:bread", "weight": 5, "count": { "min": 1, "max": 3 } },
                { "item": "minecraft:carrot", "weight": 3, "count": { "min": 1, "max": 3 } },
                { "item": "minecraft:iron_ingot", "weight": 2, "count": { "min": 1, "max": 2 } },
                { "item": "minecraft:redstone", "weight": 2, "count": { "min": 1, "max": 3 } },
                { "item": "minecraft:emerald", "weight": 1 }
              ]
            },
            {
              "name": "rare_equipment",
              "chance": 0.1,
              "rolls": 1,
              "entries": [
                { "item": "minecraft:leather_helmet", "weight": 3, "components": { "minecraft:damage": 12 } },
                { "item": "tacz:modern_kinetic_gun", "weight": 1, "chance": 0.5, "nbt": "{GunId:\\"tacz:glock_17\\",GunCurrentAmmoCount:0}" }
              ]
            }
          ]
        }
        """;

    public static final String LOOT_DESERT = """
        {
          "biomes": ["minecraft:desert", "minecraft:badlands", "minecraft:eroded_badlands", "minecraft:wooded_badlands"],
          "pools": [
            {
              "name": "desert_scrap",
              "chance": 0.85,
              "rolls": { "min": 1, "max": 2 },
              "entries": [
                { "item": "minecraft:iron_ingot", "weight": 4, "count": { "min": 1, "max": 2 } },
                { "item": "minecraft:redstone", "weight": 3, "count": { "min": 1, "max": 4 } },
                { "item": "minecraft:gold_nugget", "weight": 3, "count": { "min": 2, "max": 5 } },
                { "item": "minecraft:bread", "weight": 2, "chance": 0.6 }
              ]
            },
            {
              "name": "abandoned_equipment",
              "chance": 0.15,
              "entries": [
                { "item": "minecraft:iron_helmet", "weight": 3, "components": { "minecraft:damage": 30 } },
                { "item": "tacz:modern_kinetic_gun", "weight": 1, "nbt": { "GunId": "tacz:ak47", "GunCurrentAmmoCount": 0 } }
              ]
            }
          ]
        }
        """;

    public static final String LOOT_SNOWY = """
        {
          "biomes": ["minecraft:snowy_plains", "minecraft:snowy_taiga", "minecraft:ice_spikes", "minecraft:grove", "minecraft:snowy_slopes", "minecraft:frozen_peaks", "minecraft:jagged_peaks"],
          "pools": [
            {
              "name": "cold_supplies",
              "chance": 0.8,
              "rolls": { "min": 1, "max": 2 },
              "entries": [
                { "item": "minecraft:bread", "weight": 4, "count": { "min": 1, "max": 2 } },
                { "item": "minecraft:leather", "weight": 3, "count": { "min": 1, "max": 2 } },
                { "item": "minecraft:white_wool", "weight": 3, "count": { "min": 1, "max": 3 } },
                { "item": "minecraft:iron_ingot", "weight": 1 }
              ]
            },
            {
              "name": "rare_equipment",
              "chance": 0.1,
              "entries": [
                { "item": "minecraft:leather_helmet", "weight": 3 },
                { "item": "tacz:modern_kinetic_gun", "weight": 1, "nbt": "{GunId:\\"tacz:glock_17\\",GunCurrentAmmoCount:0}" }
              ]
            }
          ]
        }
        """;

    public static final Map<String, String> QUEST_DEFINITIONS = Map.of(
        "find_plains.json", QUEST_FIND_PLAINS,
        "visit_village.json", QUEST_VISIT_VILLAGE,
        "visit_meeting_point.json", QUEST_VISIT_MEETING_POINT);
    public static final Map<String, String> LOOT_BY_FILE = Map.of(
        "default.json", LOOT_DEFAULT, "desert.json", LOOT_DESERT, "snowy.json", LOOT_SNOWY);
}
