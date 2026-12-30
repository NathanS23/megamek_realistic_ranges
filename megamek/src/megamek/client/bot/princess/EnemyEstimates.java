/*
 * Copyright (C) 2026 The MegaMek Team. All Rights Reserved.
 *
 * This file is part of MegaMek.
 *
 * MegaMek is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License (GPL),
 * version 3 or (at your option) any later version,
 * as published by the Free Software Foundation.
 *
 * MegaMek is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * A copy of the GPL should have been included with this project;
 * if not, see <https://www.gnu.org/licenses/>.
 *
 * NOTICE: The MegaMek organization is a non-profit group of volunteers
 * creating free software for the BattleTech community.
 *
 * MechWarrior, BattleMech, `Mech and AeroTech are registered trademarks
 * of The Topps Company, Inc. All Rights Reserved.
 *
 * Catalyst Game Labs and the Catalyst Game Labs logo are trademarks of
 * InMediaRes Productions, LLC.
 *
 * MechWarrior Copyright Microsoft Corporation. MegaMek was created under
 * Microsoft's "Game Content Usage Rules"
 * <https://www.xbox.com/en-US/developers/rules> and it is not endorsed by or
 * affiliated with Microsoft.
 */
package megamek.client.bot.princess;

import jakarta.annotation.Nullable;
import megamek.common.Player;
import megamek.common.battleArmor.BattleArmor;
import megamek.common.compute.VisualSpottingRules;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Entity;
import megamek.common.units.EntityWeightClass;
import megamek.common.units.Mek;

/**
 * What a bot may know about an enemy's armor, weapons and value under the visual spotting house rule. The client of a
 * bot holds the full data of every unit it can see or detect, but a player who has not identified a unit does not know
 * that data. For such units this class returns typical values for the unit's type and weight class instead. The weight
 * class is only known when the unit is in sight; a unit that only shows on sensors is assumed to be of medium weight.
 *
 * <p>Units that the bot has identified, and all units when the rule is not used, return their real values.</p>
 */
final class EnemyEstimates {

    /**
     * Typical values of a BattleMek of a weight class.
     *
     * @param weight      weight in tons
     * @param armor       total armor
     * @param internal    total internal structure
     * @param damage      damage of all weapons at close range
     * @param battleValue battle value
     */
    private record Profile(int weight, int armor, int internal, int damage, int battleValue) {

        private Profile scaled(double factor) {
            return new Profile(weight, (int) (armor * factor), (int) (internal * factor), (int) (damage * factor),
                  (int) (battleValue * factor));
        }
    }

    private static final Profile LIGHT = new Profile(30, 80, 50, 15, 700);
    private static final Profile MEDIUM = new Profile(50, 140, 83, 25, 1100);
    private static final Profile HEAVY = new Profile(70, 200, 107, 40, 1500);
    private static final Profile ASSAULT = new Profile(90, 270, 138, 50, 2000);
    private static final Profile INFANTRY = new Profile(3, 0, 28, 10, 80);
    private static final Profile BATTLE_ARMOR = new Profile(5, 40, 5, 12, 300);

    /** Vehicles and aircraft have less structure and are cheaper than a BattleMek of the same weight class. */
    private static final double OTHER_UNIT_FACTOR = 0.7;

    private static final int LONG_RANGE = 21;
    private static final int INFANTRY_RANGE = 3;
    private static final int BATTLE_ARMOR_RANGE = 9;
    /** The share of the weapons that still reach a target beyond a third and beyond two thirds of the longest range. */
    private static final double MEDIUM_RANGE_DAMAGE = 0.6;
    private static final double LONG_RANGE_DAMAGE = 0.3;

    private static final int HEAD_ARMOR = 9;
    private static final int HEAD_INTERNAL = 3;
    private static final double TORSO_REAR_ARMOR_SHARE = 0.04;

    private EnemyEstimates() {
    }

    /**
     * @param unit   the unit, which may be a friend
     * @param viewer the bot's player
     *
     * @return {@code true} if the viewer does not know which unit it is and must use estimates
     */
    static boolean isUnidentified(@Nullable Entity unit, @Nullable Player viewer) {
        return (unit != null) && (viewer != null) && VisualSpottingRules.isActive(unit.getGame())
              && (unit.getOwner() != null) && unit.getOwner().isEnemyOf(viewer) && !unit.hasSeenEntity(viewer);
    }

    private static Profile profile(Entity unit, Player viewer) {
        if (unit.isConventionalInfantry()) {
            return INFANTRY;
        } else if (unit instanceof BattleArmor) {
            return BATTLE_ARMOR;
        }
        Profile mekProfile = MEDIUM;
        if (unit.isVisualContact(viewer)) {
            mekProfile = switch (unit.getWeightClass()) {
                case EntityWeightClass.WEIGHT_ULTRA_LIGHT, EntityWeightClass.WEIGHT_LIGHT -> LIGHT;
                case EntityWeightClass.WEIGHT_MEDIUM -> MEDIUM;
                case EntityWeightClass.WEIGHT_HEAVY -> HEAVY;
                default -> ASSAULT;
            };
        }
        return (unit instanceof Mek) ? mekProfile : mekProfile.scaled(OTHER_UNIT_FACTOR);
    }

    /** @return the unit's armor in a location, never negative */
    static int armor(Entity unit, int location, boolean isRear, @Nullable Player viewer) {
        if (!isUnidentified(unit, viewer)) {
            return Math.max(0, (unit instanceof Mek) ? unit.getArmor(location, isRear) : unit.getArmor(location));
        }
        int total = profile(unit, viewer).armor();
        if (!(unit instanceof Mek)) {
            return total / Math.max(1, unit.locations());
        } else if (location == Mek.LOC_HEAD) {
            return HEAD_ARMOR;
        } else if (isRear && unit.hasRearArmor(location)) {
            return (int) (total * TORSO_REAR_ARMOR_SHARE);
        }
        return (int) (total * mekLocationShare(location));
    }

    /** @return the unit's internal structure in a location, never negative */
    static int internal(Entity unit, int location, @Nullable Player viewer) {
        if (!isUnidentified(unit, viewer)) {
            return Math.max(0, unit.getInternal(location));
        }
        int total = profile(unit, viewer).internal();
        if (!(unit instanceof Mek)) {
            return Math.max(1, total / Math.max(1, unit.locations()));
        }
        return (location == Mek.LOC_HEAD) ? HEAD_INTERNAL : (int) (total * mekLocationShare(location));
    }

    private static double mekLocationShare(int location) {
        return switch (location) {
            case Mek.LOC_CENTER_TORSO -> 0.18;
            case Mek.LOC_RIGHT_TORSO, Mek.LOC_LEFT_TORSO -> 0.13;
            case Mek.LOC_RIGHT_ARM, Mek.LOC_LEFT_ARM -> 0.1;
            default -> 0.14;
        };
    }

    /** @return {@code true} if the viewer knows that the location is destroyed */
    static boolean isLocationBad(Entity unit, int location, @Nullable Player viewer) {
        return !isUnidentified(unit, viewer) && unit.isLocationBad(location);
    }

    /** @return the unit's total armor and internal structure */
    static int hitPoints(Entity unit, @Nullable Player viewer) {
        if (!isUnidentified(unit, viewer)) {
            return unit.getTotalArmor() + unit.getTotalInternal();
        }
        Profile profile = profile(unit, viewer);
        return profile.armor() + profile.internal();
    }

    /** @return the unit's current battle value */
    static int battleValue(Entity unit, @Nullable Player viewer) {
        return isUnidentified(unit, viewer) ? profile(unit, viewer).battleValue() : unit.calculateBattleValue();
    }

    /** @return the unit's weight in tons */
    static double weight(Entity unit, @Nullable Player viewer) {
        return isUnidentified(unit, viewer) ? profile(unit, viewer).weight() : unit.getWeight();
    }

    /** @return the longest weapon range to expect of a unit that is not identified */
    static int unidentifiedWeaponRange(Entity unit) {
        int range = LONG_RANGE;
        if (unit.isConventionalInfantry()) {
            range = INFANTRY_RANGE;
        } else if (unit instanceof BattleArmor) {
            range = BATTLE_ARMOR_RANGE;
        }
        boolean isDoubled = unit.getGame().getOptions()
              .booleanOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        return isDoubled ? range * 2 : range;
    }

    /** @return the damage to expect of all weapons of a unit that is not identified, if all of them hit */
    static double unidentifiedDamageAtRange(Entity unit, int range, Player viewer) {
        int longestRange = unidentifiedWeaponRange(unit);
        int damage = profile(unit, viewer).damage();
        if (range > longestRange) {
            return 0;
        } else if (range * 3 > longestRange * 2) {
            return damage * LONG_RANGE_DAMAGE;
        }
        return (range * 3 > longestRange) ? damage * MEDIUM_RANGE_DAMAGE : damage;
    }
}
