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

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;
import megamek.common.ECMInfo;
import megamek.common.RangeType;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.board.Coords;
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
import megamek.common.units.ProtoMek;
import megamek.common.units.Tank;
import megamek.common.units.Targetable;
import megamek.common.units.VTOL;
import megamek.common.weapons.infantry.InfantryWeapon;
import megamek.common.weapons.lasers.clan.CLChemicalLaserWeapon;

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
    private static final int PROTOMEK_STACKING_WEIGHT = 1;
    private static final int ULTRAHEAVY_PROTOMEK_STACKING_WEIGHT = 2;
    /** Heavier ProtoMeks are ultraheavy. */
    private static final int PROTOMEK_MAX_NORMAL_WEIGHT = 9;

    /** The most elevation levels a VTOL may climb or descend in a turn in which it sprints. */
    public static final int VTOL_SPRINT_MAX_ELEVATION_CHANGE = 1;

    private static final int LIGHT_AUTOCANNON_MAX_CLASS = 5;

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
     * @return {@code true} if attacks by this unit use range modifiers of +0/+1/+2/+4; never while it is airborne
     */
    public static boolean usesFlatRangeModifiers(@Nullable Entity entity) {
        return isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS) && !entity.isAirborne();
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

    /**
     * The Sniper and Range Master abilities have different rules with the flattened range modifiers. Sniper lowers the
     * modifier for extreme range by 2 and helps against targets in woods or partial cover, but no longer halves range
     * modifiers. Range Master no longer works for extreme range.
     *
     * @return {@code true} if these rules are used, also for airborne units, which keep the standard range modifiers
     */
    public static boolean usesFlatRangeAbilities(@Nullable Entity entity) {
        return isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);
    }

    /** @return {@code true} if the option to choose extreme range for Range Master is available */
    public static boolean allowsExtremeRangeMaster(IGameOptions options) {
        return !options.booleanOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);
    }

    /**
     * Applies the Sniper ability to a range modifier.
     *
     * @param modifier  the range modifier so far
     * @param isExtreme {@code true} for the modifier of extreme range
     */
    public static int sniperRangeModifier(Entity attacker, int modifier, boolean isExtreme) {
        if ((modifier <= 0) || !attacker.hasAbility(OptionsConstants.GUNNERY_SNIPER)) {
            return modifier;
        }
        if (usesFlatRangeAbilities(attacker)) {
            return isExtreme ? (modifier - 2) : modifier;
        }
        return modifier / 2;
    }

    // endregion

    // region Weapon ranges

    /**
     * Returns the multiplier for the range brackets of a mounted weapon. The two range options never stack. Use
     * {@link #scaleRange(Mounted, int)} to apply it.
     *
     * @param weapon the weapon
     *
     * @return 2 if this weapon currently has double range, 1.5 for the guns and lasers of aircraft, otherwise 1. TAG
     *       counts as a missile weapon, so that aircraft can designate targets for the missiles they guide.
     */
    public static double weaponRangeMultiplier(@Nullable Mounted<?> weapon) {
        if ((weapon == null) || !(weapon.getType() instanceof WeaponType weaponType)) {
            return 1;
        }
        Entity entity = weapon.getEntity();
        if ((entity == null) || (entity.getGame() == null) || entity.isSpaceborne()) {
            return 1;
        }
        boolean isAircraftMissile = isActive(entity,
              OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_AIRCRAFT_MISSILE_RANGE)
              && entity.isAero() && entity.isAirborne() && hasMissileRange(weapon);
        if (!canHaveLongerRange(weaponType) || (!isAircraftMissile && !isGeneralLongerRange(entity, weaponType))) {
            return 1;
        }
        boolean isAircraft = (entity instanceof Aero) || (entity.isAero() && entity.isAirborne());
        // Point defense bays have double range on aircraft too, whatever weapons are in them
        boolean isDoubled = !isAircraft || hasMissileRange(weapon) || weaponType.hasFlag(WeaponType.F_PD_BAY);
        return isDoubled ? 2 : 1.5;
    }

    /**
     * Applies the range multiplier of a weapon to one of its ranges, rounded to the nearest hex.
     *
     * @param weapon the weapon
     * @param range  the normal range
     *
     * @return the range to use
     */
    public static int scaleRange(@Nullable Mounted<?> weapon, int range) {
        double multiplier = weaponRangeMultiplier(weapon);
        return (multiplier == 1) ? range : (int) Math.round(range * multiplier);
    }

    /** Artillery ranges are rated in map sheets, so they do not change. */
    private static boolean canHaveLongerRange(WeaponType weaponType) {
        return !weaponType.hasFlag(WeaponType.F_ARTILLERY);
    }

    /** Whether the general option covers this weapon. */
    private static boolean isGeneralLongerRange(Entity entity, WeaponType weaponType) {
        return isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE)
              && !((weaponType instanceof InfantryWeapon)
              && isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_RANGE_EXCLUDES_INFANTRY));
    }

    /** Whether aircraft get the range multiplier of missiles for this weapon: missiles and TAG. */
    private static boolean hasMissileRange(Mounted<?> weapon) {
        if (weapon instanceof WeaponMounted weaponMounted) {
            List<WeaponMounted> bayWeapons = weaponMounted.getBayWeapons();
            if ((bayWeapons != null) && !bayWeapons.isEmpty()) {
                return bayWeapons.stream().allMatch(bayWeapon -> bayWeapon.getType().hasFlag(WeaponType.F_MISSILE));
            }
        }
        return weapon.getType().hasFlag(WeaponType.F_MISSILE) || weapon.getType().hasFlag(WeaponType.F_TAG);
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
        if (weaponRangeMultiplier(weapon) == 1) {
            return ranges;
        }
        int[] scaledRanges = ranges.clone();
        for (int bracket = RangeType.RANGE_SHORT; bracket <= RangeType.RANGE_EXTREME; bracket++) {
            if (ranges[bracket] < RangeType.RANGE_BEARINGS_ONLY_OUT) {
                scaledRanges[bracket] = scaleRange(weapon, ranges[bracket]);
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
        double multiplier = weaponRangeMultiplier(weapon);
        if ((distance <= 0) || (multiplier == 1)) {
            return distance;
        }
        // The shortest normal range that reaches this far once it is multiplied and rounded
        int baseRange = (int) (distance / multiplier);
        return (scaleRange(weapon, baseRange) >= distance) ? baseRange : (baseRange + 1);
    }

    // endregion

    // region Altitude

    /**
     * Whether an attack is an air-to-ground strike that is measured with the ground map ranges of the weapon instead of
     * the range brackets of aerospace combat. The altitude range rule gives these attacks a distance in ground hexes.
     * Weapon bays and capital weapons have no ground ranges and keep their aerospace brackets.
     *
     * @param game     the game
     * @param attacker the attacker
     * @param weapon   the weapon being fired
     * @param target   the target
     *
     * @return {@code true} if the attack uses {@link #strikeRanges(WeaponMounted, Mounted)}
     */
    public static boolean usesStrikeRanges(@Nullable Game game, @Nullable Entity attacker,
          @Nullable WeaponMounted weapon, @Nullable Targetable target) {
        return usesAltitudeRange(game, weapon)
              && Compute.isAirToGround(attacker, target)
              && hasStrikeRanges(attacker, weapon)
              && game.isOnGroundMap(attacker)
              && game.onTheSameBoard(attacker, target);
    }

    /**
     * @param attacker the attacker
     * @param weapon   the weapon
     *
     * @return {@code true} if the weapon has ground map ranges that an aircraft can use for a strike
     */
    public static boolean hasStrikeRanges(Entity attacker, WeaponMounted weapon) {
        return !attacker.usesWeaponBays()
              && !weapon.getType().usesCapitalRangeBrackets()
              && (weapon.getType().getLongRange() > 0);
    }

    /**
     * Returns the ranges of an aircraft's weapon in a strike: those of the same weapon on a ground unit. They are
     * doubled if a double range rule covers the weapon.
     *
     * @param weapon the weapon
     * @param ammo   the ammo to use, or {@code null}
     *
     * @return the ranges, indexed by {@link RangeType} from minimum to extreme
     */
    public static int[] strikeRanges(WeaponMounted weapon, @Nullable Mounted<?> ammo) {
        int[] ranges = weapon.getType().getBaseRanges(weapon, ammo).clone();
        for (int bracket = RangeType.RANGE_SHORT; bracket <= RangeType.RANGE_EXTREME; bracket++) {
            ranges[bracket] *= strikeRangeMultiplier(weapon);
        }
        return ranges;
    }

    /**
     * Converts the distance of a strike to the one that lies in the same bracket of the weapon's normal ranges.
     *
     * @param weapon   the weapon
     * @param distance the actual distance to the target
     *
     * @return the equivalent distance at normal range
     */
    public static int strikeToBaseRange(WeaponMounted weapon, int distance) {
        return (int) Math.ceil(distance / (double) strikeRangeMultiplier(weapon));
    }

    /** The scale of 1.5 is for the maps of aerospace combat only; on the ground map every covered weapon is doubled. */
    private static int strikeRangeMultiplier(WeaponMounted weapon) {
        return (weaponRangeMultiplier(weapon) > 1) ? 2 : 1;
    }

    /**
     * @param game   the game
     * @param weapon the weapon being fired
     *
     * @return {@code true} if the altitude range rule applies to this weapon. It never applies to bombs and artillery.
     */
    public static boolean usesAltitudeRange(@Nullable Game game, @Nullable WeaponMounted weapon) {
        return isActive(game, OptionsConstants.ADVANCED_COMBAT_HOUSE_ALTITUDE_RANGE)
              && (weapon != null)
              && !weapon.getType().hasFlag(WeaponType.F_ARTILLERY)
              && !weapon.getType().hasFlag(WeaponType.F_DIVE_BOMB)
              && !weapon.getType().hasFlag(WeaponType.F_ALT_BOMB);
    }

    /**
     * Returns the hexes of range that each altitude level adds under the altitude range rule, whatever the weapon.
     *
     * @param isAirborneAttacker whether the attacker is airborne
     * @param isAirborneTarget   whether the target is airborne
     *
     * @return 2 in air-to-air combat, 4 for attacks from the air to the ground or the other way round
     */
    public static int hexesPerAltitude(boolean isAirborneAttacker, boolean isAirborneTarget) {
        return (isAirborneAttacker && isAirborneTarget) ? 2 : 4;
    }

    /**
     * Applies the altitude range rule to a distance found by the standard rules. Only attacks between units on the
     * same ground map change.
     *
     * @param game       the game
     * @param attacker   the attacker, or the C3 unit whose distance is used for the attack
     * @param weapon     the weapon being fired
     * @param target     the target
     * @param distance   the standard effective distance, including the standard altitude adjustment
     * @param isStrafing whether this is a strafing attack, which stays at range 0
     *
     * @return the effective distance to use
     */
    public static int altitudeAdjustedDistance(Game game, Entity attacker, @Nullable WeaponMounted weapon,
          @Nullable Targetable target, int distance, boolean isStrafing) {
        if (isStrafing || (target == null) || !usesAltitudeRange(game, weapon)
              || !game.onTheSameBoard(attacker, target) || !game.isOnGroundMap(attacker)) {
            return distance;
        }

        int hexesPerAltitude = hexesPerAltitude(attacker.isAirborne(), target.isAirborne());
        if (Compute.isAirToGround(attacker, target)) {
            // The standard distance is always 0
            return distanceFromFlightPath(attacker, target) + (hexesPerAltitude * attacker.getAltitude());
        } else if (Compute.isAirToAir(game, attacker, target)) {
            // The standard distance includes 1 per level; VTOLs count as one level higher there
            int targetAltitude = target.getAltitude() + (target.isAirborneVTOLorWIGE() ? 1 : 0);
            return distance + ((hexesPerAltitude - 1) * Math.abs(attacker.getAltitude() - targetAltitude));
        } else if (Compute.isGroundToAir(attacker, target)) {
            // The standard distance includes 1 per level for weapon bays and 2 for all others
            int standardHexesPerAltitude = attacker.usesWeaponBays() ? 1 : 2;
            return distance + ((hexesPerAltitude - standardHexesPerAltitude) * target.getAltitude());
        } else if (attacker.isDropping() && (target.getAltitude() == 0)) {
            // The standard distance includes 2 per level
            return distance + ((hexesPerAltitude - 2) * attacker.getAltitude());
        }
        return distance;
    }

    /** Returns the horizontal distance from the nearest hex the aircraft was in this turn to the target. */
    private static int distanceFromFlightPath(Entity aircraft, Targetable target) {
        List<Coords> flightPath = new ArrayList<>(aircraft.getPassedThrough());
        flightPath.add(aircraft.getPosition());
        List<Coords> targetHexes = new ArrayList<>(target.getSecondaryPositions().values());
        targetHexes.add(target.getPosition());

        int distance = Integer.MAX_VALUE;
        for (Coords flightHex : flightPath) {
            for (Coords targetHex : targetHexes) {
                if ((flightHex != null) && (targetHex != null)) {
                    distance = Math.min(distance, flightHex.distance(targetHex));
                }
            }
        }
        return (distance == Integer.MAX_VALUE) ? 0 : distance;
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
              * longerRangeBattleValueMultiplier(entity, weaponType);
    }

    /**
     * @param entity     the unit carrying the weapon
     * @param weaponType the weapon
     *
     * @return the BV multiplier for flattened range modifiers; 1 if the rule is off or the weapon has no range
     */
    public static double flatRangeModifierBattleValueMultiplier(@Nullable Entity entity, WeaponType weaponType) {
        int longRange = baseLongRange(weaponType);
        // Aircraft use the standard modifiers in flight, so they do not pay for the rule
        if ((longRange <= 0) || (entity instanceof Aero)
              || !isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS)) {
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
     * @return the BV multiplier for longer weapon ranges; 1 if the ranges of the weapon do not change on this unit
     */
    public static double longerRangeBattleValueMultiplier(@Nullable Entity entity, WeaponType weaponType) {
        int longRange = baseLongRange(weaponType);
        // Jumpships, WarShips and space stations never leave space
        if ((longRange <= 0) || !canHaveLongerRange(weaponType) || (entity instanceof Jumpship)) {
            return 1;
        }
        boolean isMissile = weaponType.hasFlag(WeaponType.F_MISSILE);
        boolean isAircraftMissile = (entity instanceof Aero) && isMissile
              && isActive(entity, OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_AIRCRAFT_MISSILE_RANGE);
        if (!isAircraftMissile && !isGeneralLongerRange(entity, weaponType)) {
            return 1;
        }
        if ((entity instanceof Aero) && !isMissile) {
            // 1.5 times the range
            return (longRange <= 9) ? 1.05 : 1.1;
        }
        return (longRange <= 9) ? 1.1 : 1.2;
    }

    /** Torpedoes only have underwater ranges. TAG does no damage, so its longer range never costs BV. */
    private static int baseLongRange(WeaponType weaponType) {
        if (weaponType.hasFlag(WeaponType.F_TAG)) {
            return 0;
        }
        return Math.max(weaponType.getLongRange(), weaponType.getWLongRange());
    }

    // endregion

    // region Sensors and electronic warfare

    /**
     * Applies the double sensor range rule to a sensor, visual or active probe range. Zero and negative values, which
     * stand for a unit's own hex and for no system at all, do not change.
     *
     * @param entity the unit using the system
     * @param range  the normal range
     *
     * @return the range to use
     */
    public static int sensorRange(@Nullable Entity entity, int range) {
        return hasLongerSensorRange(entity, range) ? range * 2 : range;
    }

    /**
     * Applies the double sensor range rule to the radius of an ECM or ECCM field, which only grows to 1.5 times its
     * size, rounded to the nearest hex: 9 hexes for a standard suite. Zero and negative values do not change.
     *
     * @param entity the unit using the system
     * @param range  the normal radius
     *
     * @return the radius to use
     */
    public static int ecmRange(@Nullable Entity entity, int range) {
        return hasLongerSensorRange(entity, range) ? (int) Math.round(range * 1.5) : range;
    }

    private static boolean hasLongerSensorRange(@Nullable Entity entity, int range) {
        return (range > 0)
              && isActive(entity, OptionsConstants.ADVANCED_HOUSE_DOUBLE_SENSOR_RANGE)
              && !entity.isSpaceborne();
    }

    /**
     * @param game the game
     *
     * @return the share of a unit's BV that each unit in its C3 or C3i network adds: 5 percent, or half of that under
     *       the house rule
     */
    public static double c3BVMultiplier(@Nullable Game game) {
        return isActive(game, OptionsConstants.ADVANCED_HOUSE_HALF_C3_BV) ? 0.025 : 0.05;
    }

    /**
     * Whether an indirect attack is spared the penalty for a spotter that attacks this turn, because both share a C3 or
     * C3i network that enemy ECM does not break.
     *
     * @param game     the game
     * @param attacker the unit firing indirectly
     * @param spotter  its spotter
     *
     * @return {@code true} if the C3 spotting rule is used and the two units are linked
     */
    public static boolean isC3Spotting(Game game, Entity attacker, Entity spotter) {
        return isActive(game, OptionsConstants.ADVANCED_COMBAT_HOUSE_C3_SPOTTING)
              && ComputeC3Spotter.isLinked(game, attacker, spotter, null);
    }

    /**
     * Whether a spotter is spared the penalty to its own weapon attacks, because it spots for its C3 or C3i network
     * only. It must be linked to at least one other unit, and no unit outside the network may use it as the spotter for
     * an indirect attack declared so far.
     *
     * @param game    the game
     * @param spotter the unit that spots and attacks
     *
     * @return {@code true} if the C3 spotting rule spares it the penalty
     */
    public static boolean spotsForC3NetworkOnly(Game game, Entity spotter) {
        if (!isActive(game, OptionsConstants.ADVANCED_COMBAT_HOUSE_C3_SPOTTING)
              || !(spotter.hasC3() || spotter.hasC3i())) {
            return false;
        }
        List<ECMInfo> ecmInfo = ComputeECM.computeAllEntitiesECMInfo(game.getEntitiesVector());
        boolean isLinked = game.getEntitiesVector().stream()
              .anyMatch(other -> ComputeC3Spotter.isLinked(game, other, spotter, ecmInfo));
        return isLinked && game.getActionsVector().stream()
              .filter(WeaponAttackAction.class::isInstance)
              .map(WeaponAttackAction.class::cast)
              .filter(attack -> isIndirectAttackSpottedBy(game, attack, spotter))
              .allMatch(attack -> ComputeC3Spotter.isLinked(game, attack.getEntity(game), spotter, ecmInfo));
    }

    private static boolean isIndirectAttackSpottedBy(Game game, WeaponAttackAction attack, Entity spotter) {
        Entity attacker = attack.getEntity(game);
        Targetable target = attack.getTarget(game);
        if ((attacker == null) || (target == null) || attacker.equals(spotter)
              || !Targetable.isSameTarget(spotter.getSpotTarget(game), target)) {
            return false;
        }
        Mounted<?> weapon = attacker.getEquipment(attack.getWeaponId());
        return (weapon != null) && weapon.hasModes() && weapon.curMode().isIndirect()
              && spotter.equals(Compute.findSpotter(game, attacker, target));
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
     * @param game the current game
     *
     * @return {@code true} if the shots of a hit that did not hit the target themselves go on to other units
     */
    public static boolean usesClusterSpillover(@Nullable Game game) {
        return isActive(game, OptionsConstants.ADVANCED_COMBAT_HOUSE_CLUSTER_HEX_SPILLOVER);
    }

    /**
     * @param game the current game
     *
     * @return {@code true} if attacks that miss completely go on to other units and terrain
     */
    public static boolean usesStrayShots(@Nullable Game game) {
        return isActive(game, OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAY_SHOTS);
    }

    /**
     * @param game the current game
     *
     * @return the to-hit modifier of shots left over from an attack that hit
     */
    public static int clusterSpilloverModifier(Game game) {
        return game.getOptions().intOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_CLUSTER_SPILLOVER_MODIFIER);
    }

    /**
     * @param game the current game
     *
     * @return the to-hit modifier of shots from an attack that missed completely
     */
    public static int primaryMissModifier(Game game) {
        return game.getOptions().intOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_PRIMARY_MISS_MODIFIER);
    }

    // endregion

    // region Stacking

    /**
     * Returns how much a unit counts towards the stacking limit, in quarter units, so that the totals stay exact. Light
     * vehicles, infantry and ProtoMeks count less than {@link #FULL_STACKING_WEIGHT} while their stacking rules are on.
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
        if ((entity instanceof ProtoMek)
              && isActive(entity, OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_PROTOMEK_STACKING)) {
            return (entity.getWeight() > PROTOMEK_MAX_NORMAL_WEIGHT) ? ULTRAHEAVY_PROTOMEK_STACKING_WEIGHT
                  : PROTOMEK_STACKING_WEIGHT;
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

    /**
     * @param entity the moving unit
     *
     * @return {@code true} if this is a ground vehicle, which may not evade while the house rule for VTOLs is on
     */
    public static boolean isBarredFromEvading(@Nullable Entity entity) {
        return (entity instanceof Tank) && !(entity instanceof VTOL)
              && isActive(entity, OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_VTOL_SPRINT_EVADE);
    }

    private static boolean isVTOLManeuverAllowed(@Nullable Entity entity, String tacOpsOptionName) {
        return (entity instanceof VTOL)
              && isActive(entity, OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_VTOL_SPRINT_EVADE)
              && isActive(entity, tacOpsOptionName);
    }

    // endregion

    // region Strafing

    /**
     * @param game the game
     *
     * @return {@code true} if the house rule decides which weapons may strafe, instead of the standard rule that allows
     *       only direct-fire energy weapons
     */
    public static boolean usesStrafingWeaponRule(@Nullable Game game) {
        return isActive(game, OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAFE_BURST_WEAPONS_ONLY);
    }

    /**
     * Returns whether a weapon may strafe under the house rule: lasers, machine guns, flamers, autocannons of class 2
     * and 5, and all Ultra and Rotary autocannons. A weapon bay may strafe if all of its weapons may. This does not
     * check if the rule is in use.
     *
     * @param weapon the weapon
     *
     * @return {@code true} if the weapon may strafe
     *
     * @see #usesStrafingWeaponRule(Game)
     */
    public static boolean isStrafingWeapon(WeaponMounted weapon) {
        List<WeaponMounted> bayWeapons = weapon.getBayWeapons();
        return bayWeapons.isEmpty() ? isStrafingWeapon(weapon.getType())
              : bayWeapons.stream().allMatch(bayWeapon -> isStrafingWeapon(bayWeapon.getType()));
    }

    private static boolean isStrafingWeapon(WeaponType weaponType) {
        if (weaponType.hasFlag(WeaponType.F_AMS)) {
            return false;
        }
        if (weaponType.hasAnyFlag(WeaponType.F_LASER, WeaponType.F_MG, WeaponType.F_MGA, WeaponType.F_FLAMER)
              || (weaponType instanceof CLChemicalLaserWeapon)) {
            return true;
        }
        return switch (weaponType.getAmmoType()) {
            case AC_ULTRA, AC_ULTRA_THB, AC_ROTARY -> true;
            case AC, LAC, AC_PRIMITIVE, AC_IMP -> weaponType.getRackSize() <= LIGHT_AUTOCANNON_MAX_CLASS;
            default -> false;
        };
    }

    // endregion
}
