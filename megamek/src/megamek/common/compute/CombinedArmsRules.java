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
package megamek.common.compute;

import java.util.List;

import jakarta.annotation.Nullable;
import megamek.common.RangeType;
import megamek.common.equipment.AmmoType.AmmoTypeEnum;
import megamek.common.equipment.Mounted;
import megamek.common.equipment.WeaponMounted;
import megamek.common.equipment.WeaponType;
import megamek.common.game.Game;
import megamek.common.options.IGameOptions;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Aero;
import megamek.common.units.Entity;
import megamek.common.units.EntityMovementMode;
import megamek.common.units.Infantry;
import megamek.common.units.Jumpship;
import megamek.common.units.Tank;
import megamek.common.units.VTOL;
import megamek.common.weapons.infantry.InfantryWeapon;

/**
 * The combined-arms house rules: flattened range modifiers, doubled weapon and sensor ranges, light vehicle stacking
 * and VTOL sprinting. Each rule has its own game option and none has any effect while its option is off. Units that
 * are not part of a game have no game options, so no house rule applies to them.
 */
public final class CombinedArmsRules {

    /** Combat and support vehicles up to this weight may count as half a unit for stacking. */
    public static final double LIGHT_VEHICLE_MAX_WEIGHT = 25;

    /** The stacking weight of a normal unit, in quarter units. */
    public static final int FULL_STACKING_WEIGHT = 4;

    private static final int LIGHT_VEHICLE_STACKING_WEIGHT = 2;
    private static final int INFANTRY_STACKING_WEIGHT = 1;

    /** The most elevation levels a VTOL may climb or descend in a turn in which it sprints. */
    public static final int VTOL_SPRINT_MAX_ELEVATION_CHANGE = 1;

    private CombinedArmsRules() {}

    private static boolean isActive(@Nullable Game game, String optionName) {
        IGameOptions options = (game == null) ? null : game.getOptions();
        return (options != null) && options.booleanOption(optionName);
    }

    private static boolean isActive(@Nullable Entity entity, String optionName) {
        return (entity != null) && isActive(entity.getGame(), optionName);
    }

    // region Range modifiers

    /**
     * @param entity the attacking unit
     *
     * @return {@code true} if attacks by this unit use range modifiers of +0/+1/+2/+4
     */
    public static boolean usesFlatRangeModifiers(@Nullable Entity entity) {
        return isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);
    }

    /**
     * @param entity           the attacking unit
     * @param standardModifier a standard range modifier of 0, 2, 4 or 6
     *
     * @return the range modifier to use for the attack
     */
    public static int rangeModifier(@Nullable Entity entity, int standardModifier) {
        return usesFlatRangeModifiers(entity) ? flattenRangeModifier(standardModifier) : standardModifier;
    }

    /**
     * Converts a standard range modifier to its flattened value: +2 becomes +1, +4 becomes +2 and +6 becomes +4. The
     * odd steps that only infantry weapons have are rounded up. Zero and negative modifiers do not change.
     *
     * @param standardModifier the standard range modifier
     *
     * @return the flattened range modifier
     */
    public static int flattenRangeModifier(int standardModifier) {
        if (standardModifier <= 0) {
            return standardModifier;
        }
        return (standardModifier >= 6) ? 4 : (standardModifier + 1) / 2;
    }

    // endregion

    // region Weapon ranges

    /**
     * Returns the multiplier for the range brackets of a mounted weapon. The two range options never stack.
     *
     * @param weapon the weapon
     *
     * @return 2 if this weapon currently has double range, otherwise 1
     */
    public static int weaponRangeMultiplier(@Nullable Mounted<?> weapon) {
        if ((weapon == null) || !(weapon.getType() instanceof WeaponType weaponType)) {
            return 1;
        }
        Entity entity = weapon.getEntity();
        if ((entity == null) || (entity.getGame() == null) || entity.isSpaceborne()) {
            return 1;
        }
        boolean isAircraftMissile = isActive(entity,
              OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_AIRCRAFT_MISSILE_RANGE)
              && entity.isAero() && entity.isAirborne() && isMissileWeapon(weapon);
        return canHaveDoubleRange(weaponType) && (isAircraftMissile || isGeneralDoubleRange(entity, weaponType)) ? 2 : 1;
    }

    /** Artillery ranges are rated in map sheets, so they do not change. */
    private static boolean canHaveDoubleRange(WeaponType weaponType) {
        return !weaponType.hasFlag(WeaponType.F_ARTILLERY);
    }

    private static boolean isGeneralDoubleRange(Entity entity, WeaponType weaponType) {
        return isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE)
              && !((weaponType instanceof InfantryWeapon)
              && isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_RANGE_EXCLUDES_INFANTRY));
    }

    private static boolean isMissileWeapon(Mounted<?> weapon) {
        if (weapon instanceof WeaponMounted weaponMounted) {
            List<WeaponMounted> bayWeapons = weaponMounted.getBayWeapons();
            if ((bayWeapons != null) && !bayWeapons.isEmpty()) {
                return bayWeapons.stream().allMatch(bayWeapon -> bayWeapon.getType().hasFlag(WeaponType.F_MISSILE));
            }
        }
        return weapon.getType().hasFlag(WeaponType.F_MISSILE);
    }

    /**
     * Applies the double range rules to a weapon's range brackets. The minimum range never changes, and neither does
     * the extreme range of a bearings-only launch, which is effectively unlimited.
     *
     * @param weapon the weapon
     * @param ranges its ranges, indexed by {@link RangeType} from minimum to extreme; not modified
     *
     * @return the ranges to use
     */
    public static int[] scaleRanges(@Nullable Mounted<?> weapon, int[] ranges) {
        int multiplier = weaponRangeMultiplier(weapon);
        if (multiplier == 1) {
            return ranges;
        }
        int[] scaledRanges = ranges.clone();
        for (int bracket = RangeType.RANGE_SHORT; bracket <= RangeType.RANGE_EXTREME; bracket++) {
            if (ranges[bracket] < RangeType.RANGE_BEARINGS_ONLY_OUT) {
                scaledRanges[bracket] = ranges[bracket] * multiplier;
            }
        }
        return scaledRanges;
    }

    /**
     * Converts a distance to the one that lies in the same bracket of the weapon's normal ranges. Use this to compare
     * a distance with the unmodified ranges of a weapon type, such as when damage varies with range.
     *
     * @param weapon   the weapon
     * @param distance the actual distance to the target
     *
     * @return the equivalent distance at normal range
     */
    public static int toBaseRange(@Nullable Mounted<?> weapon, int distance) {
        int multiplier = weaponRangeMultiplier(weapon);
        return (distance <= 0) ? distance : ((distance + multiplier) - 1) / multiplier;
    }

    // endregion

    // region Battle Value

    /**
     * Returns the multiplier for a weapon's offensive BV from the flattened range modifier and double range rules.
     * This does not depend on whether an aircraft is airborne, so that its BV is the same in the lobby and in play.
     *
     * @param entity the unit carrying the weapon
     * @param weaponType the weapon
     *
     * @return the BV multiplier; 1 if no rule applies
     */
    public static double weaponBattleValueMultiplier(@Nullable Entity entity, WeaponType weaponType) {
        return flatRangeModifierBattleValueMultiplier(entity, weaponType)
              * doubleRangeBattleValueMultiplier(entity, weaponType);
    }

    /**
     * @param entity     the unit carrying the weapon
     * @param weaponType the weapon
     *
     * @return the BV multiplier for flattened range modifiers; 1 if the rule is off or the weapon has no range
     */
    public static double flatRangeModifierBattleValueMultiplier(@Nullable Entity entity, WeaponType weaponType) {
        int longRange = baseLongRange(weaponType);
        if ((longRange <= 0) || !usesFlatRangeModifiers(entity)) {
            return 1;
        }
        if (longRange <= 9) {
            return 1.05;
        }
        return (longRange <= 15) ? 1.15 : 1.25;
    }

    /**
     * @param entity     the unit carrying the weapon
     * @param weaponType the weapon
     *
     * @return the BV multiplier for double range; 1 if the weapon does not get double range on this unit
     */
    public static double doubleRangeBattleValueMultiplier(@Nullable Entity entity, WeaponType weaponType) {
        int longRange = baseLongRange(weaponType);
        // Jumpships, WarShips and space stations never leave space
        if ((longRange <= 0) || !canHaveDoubleRange(weaponType) || (entity instanceof Jumpship)) {
            return 1;
        }
        boolean isAircraftMissile = (entity instanceof Aero) && weaponType.hasFlag(WeaponType.F_MISSILE)
              && isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_AIRCRAFT_MISSILE_RANGE);
        if (!isAircraftMissile && !isGeneralDoubleRange(entity, weaponType)) {
            return 1;
        }
        return (longRange <= 9) ? 1.1 : 1.2;
    }

    /** Torpedoes only have underwater ranges. */
    private static int baseLongRange(WeaponType weaponType) {
        return Math.max(weaponType.getLongRange(), weaponType.getWLongRange());
    }

    // endregion

    // region Sensors and electronic warfare

    /**
     * Applies the double sensor range rule to a sensor, visual, ECM, ECCM or active probe range. Zero and negative
     * values, which stand for a unit's own hex and for no system at all, do not change.
     *
     * @param entity the unit using the system
     * @param range  the normal range
     *
     * @return the range to use
     */
    public static int sensorRange(@Nullable Entity entity, int range) {
        boolean isDoubled = (range > 0)
              && isActive(entity, OptionsConstants.ADVANCED_HOUSE_DOUBLE_SENSOR_RANGE)
              && !entity.isSpaceborne();
        return isDoubled ? range * 2 : range;
    }

    // endregion

    // region Combat

    /**
     * @param game the current game
     *
     * @return {@code true} if flamer and machine gun damage carries over from destroyed infantry to other infantry
     */
    public static boolean usesInfantryDamageSpillover(@Nullable Game game) {
        return isActive(game, OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER);
    }

    /**
     * @param game the current game
     *
     * @return {@code true} if damage that spills over between infantry can hit friends of the attacker
     */
    public static boolean allowsSpilloverFriendlyFire(@Nullable Game game) {
        return isActive(game, OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_SPILLOVER_FRIENDLY_FIRE);
    }

    /**
     * @param game         the current game
     * @param launcherType the ammo type of a missile launcher
     *
     * @return {@code true} if missiles from this launcher that miss may hit other units in the target's hex. This is
     *       the case for all LRMs and SRMs except Streaks.
     */
    public static boolean canHaveStrayMissiles(@Nullable Game game, AmmoTypeEnum launcherType) {
        return isActive(game, OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAY_MISSILES)
              && launcherType.isAnyOf(AmmoTypeEnum.LRM, AmmoTypeEnum.LRM_IMP, AmmoTypeEnum.LRM_PRIMITIVE,
              AmmoTypeEnum.LRM_TORPEDO, AmmoTypeEnum.EXLRM, AmmoTypeEnum.NLRM, AmmoTypeEnum.NLRM_TORPEDO,
              AmmoTypeEnum.SRM, AmmoTypeEnum.SRM_IMP, AmmoTypeEnum.SRM_PRIMITIVE, AmmoTypeEnum.SRM_ADVANCED,
              AmmoTypeEnum.SRM_TORPEDO, AmmoTypeEnum.MML);
    }

    // endregion

    // region Stacking

    /**
     * Returns how much a unit counts towards the stacking limit, in quarter units, so that the totals stay exact. Light
     * vehicles and infantry count less than {@link #FULL_STACKING_WEIGHT} while their stacking rules are on.
     *
     * @param entity the unit
     *
     * @return the stacking weight of the unit
     */
    public static int stackingWeight(Entity entity) {
        if ((entity instanceof Infantry)
              && isActive(entity, OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_INFANTRY_STACKING)) {
            return INFANTRY_STACKING_WEIGHT;
        }
        if (isLightVehicle(entity)
              && isActive(entity, OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_LIGHT_VEHICLE_STACKING)) {
            return LIGHT_VEHICLE_STACKING_WEIGHT;
        }
        return FULL_STACKING_WEIGHT;
    }

    private static boolean isLightVehicle(Entity entity) {
        if (!(entity instanceof Tank) || (entity.getWeight() > LIGHT_VEHICLE_MAX_WEIGHT)) {
            return false;
        }
        EntityMovementMode movementMode = entity.getMovementMode();
        return movementMode.isWheeled() || movementMode.isHover()
              || (movementMode.isTracked() && !entity.isSupportVehicle());
    }

    // endregion

    // region VTOL movement

    /**
     * @param entity the moving unit
     *
     * @return {@code true} if this is a VTOL that may use TacOps Sprinting under the house rule
     */
    public static boolean canVTOLSprint(@Nullable Entity entity) {
        return isVTOLManeuverAllowed(entity, OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_SPRINT);
    }

    /**
     * @param entity the moving unit
     *
     * @return {@code true} if this is a VTOL that may use TacOps Evading under the house rule
     */
    public static boolean canVTOLEvade(@Nullable Entity entity) {
        return isVTOLManeuverAllowed(entity, OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_EVADE);
    }

    private static boolean isVTOLManeuverAllowed(@Nullable Entity entity, String tacOpsOptionName) {
        return (entity instanceof VTOL)
              && isActive(entity, OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_VTOL_SPRINT_EVADE)
              && isActive(entity, tacOpsOptionName);
    }

    // endregion
}
