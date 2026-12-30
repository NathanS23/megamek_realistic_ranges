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

import jakarta.annotation.Nullable;
import megamek.common.Hex;
import megamek.common.LosEffects;
import megamek.common.Player;
import megamek.common.battleArmor.BattleArmor;
import megamek.common.board.Board;
import megamek.common.enums.GamePhase;
import megamek.common.equipment.AmmoMounted;
import megamek.common.equipment.AmmoType;
import megamek.common.equipment.WeaponMounted;
import megamek.common.equipment.WeaponType;
import megamek.common.game.Game;
import megamek.common.options.IGameOptions;
import megamek.common.options.OptionsConstants;
import megamek.common.planetaryConditions.IlluminationLevel;
import megamek.common.planetaryConditions.Light;
import megamek.common.planetaryConditions.PlanetaryConditions;
import megamek.common.units.Entity;
import megamek.common.units.EntityMovementType;
import megamek.common.units.Mek;
import megamek.common.units.Tank;
import megamek.common.units.Targetable;
import megamek.common.units.Terrains;
import megamek.common.units.VTOL;
import megamek.common.weapons.flamers.clan.CLHeavyFlamer;
import megamek.common.weapons.flamers.innerSphere.ISHeavyFlamer;
import megamek.common.weapons.battleArmor.clan.CLBAFlamerHeavy;
import megamek.common.weapons.infantry.InfantryWeapon;

/**
 * House rules for spotting units by eye in double-blind games on ground maps. How far away a unit can be seen depends
 * on its size, its movement, its heat and the weapons it fired. Units seen from further away than the full
 * identification range are only contacts: they can be attacked, but the players do not learn what they are.
 *
 * <p>All rules here need both double-blind and {@link OptionsConstants#ADVANCED_HOUSE_VISUAL_SPOTTING}.</p>
 */
public final class VisualSpottingRules {

    /** What an observer learns about a target by looking at it, from least to most. */
    public enum Identification {
        /** The target is not seen. */
        NONE,
        /** The observer sees that there is a unit and its class, and can attack it. */
        CONTACT,
        /** The observer sees which unit it is. */
        FULL
    }

    /** How visible the fire of a weapon is, from least to most. */
    public enum WeaponSignature {
        NONE,
        SMALL_ARMS,
        STANDARD,
        HEAVY
    }

    private enum MovementSignature {
        NONE,
        WALK,
        RUN,
        JUMP
    }

    private static final int AERO_RANGE = 100;
    private static final int AERO_OVER_CLUTTER_RANGE = 40;
    private static final int LARGE_UNIT_RANGE = 80;
    private static final int SMALL_UNIT_RANGE = 50;
    private static final int INFANTRY_RANGE = 10;
    private static final double LIGHT_VEHICLE_MAX_WEIGHT = 35;

    private static final int WALK_BONUS = 15;
    private static final int INFANTRY_WALK_BONUS = 10;
    private static final int RUN_BONUS = 30;
    private static final int JUMP_MIN_RANGE = 90;
    private static final int RANGE_PER_HEAT = 2;
    private static final int SMALL_ARMS_MIN_RANGE = 25;
    private static final int STANDARD_FIRE_MIN_RANGE = 60;
    private static final int HEAVY_FIRE_MIN_RANGE = 85;
    private static final int HEAVY_MISSILE_RACK_SIZE = 10;

    /** The heat from which a unit shows through woods, darkness and fog. */
    private static final int THERMAL_HEAT = 10;

    private static final double INFANTRY_OPTICS = 0.5;
    private static final double THERMAL_MIN_VISIBILITY = 0.75;
    private static final double ILLUMINATED_VISIBILITY = 0.75;
    private static final double REDUCED_VISIBILITY = 0.5;
    private static final double POOR_VISIBILITY = 0.25;

    private static final double FULL_ID_FRACTION = 0.5;
    private static final double TARGETING_COMPUTER_ID_FRACTION = 0.75;
    private static final double PROBE_ID_FRACTION = 1;

    /** The to-hit modifier for firing at a target that only shows on sensors. */
    public static final int SENSOR_LOCK_MODIFIER = 2;

    private static final int SEISMIC_STATIONARY_RANGE = 5;
    private static final int SEISMIC_WALK_RANGE = 25;
    private static final int SEISMIC_RUN_RANGE = 40;
    private static final int SEISMIC_JUMP_OR_MISSILE_RANGE = 60;

    private VisualSpottingRules() {
    }

    /**
     * @param game the current game
     *
     * @return {@code true} if the game uses the visual spotting rules
     */
    public static boolean isActive(@Nullable Game game) {
        IGameOptions options = (game == null) ? null : game.getOptions();
        return (options != null)
              && options.booleanOption(OptionsConstants.ADVANCED_HOUSE_VISUAL_SPOTTING)
              && options.booleanOption(OptionsConstants.ADVANCED_DOUBLE_BLIND);
    }

    /**
     * @param game     the current game
     * @param observer the unit looking for the target
     * @param target   the unit or other target
     *
     * @return {@code true} if the visual spotting rules decide whether the observer sees the target. Only units on
     *       ground maps are covered; anything else is seen at the standard ranges.
     */
    public static boolean appliesTo(@Nullable Game game, @Nullable Entity observer, @Nullable Targetable target) {
        return isActive(game) && (observer != null) && (target instanceof Entity) && isOnGroundMap(game, target)
              && isOnGroundMap(game, observer);
    }

    private static boolean isOnGroundMap(Game game, Targetable unit) {
        Board board = game.getBoard(unit);
        return (board != null) && board.isGround();
    }

    // region Spotting range

    /**
     * @param game     the current game
     * @param observer the unit looking for the target
     * @param target   the unit to be seen
     *
     * @return the distance in hexes up to which the observer can see the target, not counting smoke, camouflage and
     *       anything that blocks the line of sight
     */
    public static int getEffectiveVisualSpotRange(Game game, Entity observer, Entity target) {
        boolean isIlluminated = target.isIlluminated()
              || ((target.getPosition() != null) && !IlluminationLevel.determineIlluminationLevel(game,
              target.getBoardId(), target.getPosition()).isNone());
        return getEffectiveVisualSpotRange(game, observer, target, isIlluminated);
    }

    static int getEffectiveVisualSpotRange(Game game, Entity observer, Entity target, boolean isIlluminated) {
        if (AirProxyRules.isBlind(observer)) {
            return 0;
        }
        double range = signatureRange(game, target) * opticsMultiplier(observer)
              * visibilityMultiplier(game, observer, isIlluminated, isThermallyVisible(game, target)
              || hasFired(game, target));
        return Math.max(1, (int) range);
    }

    /**
     * @param game     the current game
     * @param observer the unit looking for the target
     * @param target   the unit to be seen
     *
     * @return the distance in hexes up to which the observer can tell exactly which unit the target is
     */
    public static int getFullIdRange(Game game, Entity observer, Entity target) {
        return Math.max(1,
              (int) (getEffectiveVisualSpotRange(game, observer, target) * fullIdFraction(observer, target)));
    }

    /**
     * @param observer      the unit looking around
     * @param isIlluminated {@code true} if the target is lit up
     *
     * @return the range at which the observer sees a standing, cold BattleMek, to give players an idea of its sight
     */
    public static int referenceRange(Entity observer, boolean isIlluminated) {
        double range = LARGE_UNIT_RANGE * opticsMultiplier(observer)
              * visibilityMultiplier(observer.getGame(), observer, isIlluminated, false);
        return Math.max(1, (int) range);
    }

    /** @return {@code true} if {@link #referenceRange(Entity, boolean)} replaces the observer's standard sight */
    public static boolean usesReferenceRange(Entity observer) {
        return isActive(observer.getGame()) && isOnGroundMap(observer.getGame(), observer);
    }

    /** The range at which an unaided observer sees the target in clear daylight. */
    private static int signatureRange(Game game, Entity target) {
        int range = silhouetteRange(game, target);
        if (target.isShutDown()) {
            return range;
        }

        int minRange = 0;
        switch (movementSignature(game, target)) {
            case WALK -> range += target.isConventionalInfantry() ? INFANTRY_WALK_BONUS : WALK_BONUS;
            case RUN -> range += RUN_BONUS;
            case JUMP -> minRange = JUMP_MIN_RANGE;
            default -> { }
        }
        range += Math.max(0, target.heat) * RANGE_PER_HEAT;

        if (isRecent(game, target.getLastRoundFiredHeavy())) {
            minRange = Math.max(minRange, HEAVY_FIRE_MIN_RANGE);
        } else if (isRecent(game, target.getLastRoundFired())) {
            minRange = Math.max(minRange, STANDARD_FIRE_MIN_RANGE);
        } else if (isRecent(game, target.getLastRoundFiredSmallArms())) {
            minRange = Math.max(minRange, SMALL_ARMS_MIN_RANGE);
        }
        return Math.max(range, minRange);
    }

    private static int silhouetteRange(Game game, Entity target) {
        if (target.isConventionalInfantry()) {
            return INFANTRY_RANGE;
        } else if (target.isAirborneAeroOnGroundMap()) {
            return isLowOverClutter(game, target) ? AERO_OVER_CLUTTER_RANGE : AERO_RANGE;
        } else if (target.isShutDown() || (target instanceof BattleArmor) || (target instanceof VTOL)) {
            return SMALL_UNIT_RANGE;
        } else if (target instanceof Mek) {
            return LARGE_UNIT_RANGE;
        }
        boolean isLarge = ((target instanceof Tank) || target.isAero())
              && (target.getWeight() > LIGHT_VEHICLE_MAX_WEIGHT);
        return isLarge ? LARGE_UNIT_RANGE : SMALL_UNIT_RANGE;
    }

    private static boolean isLowOverClutter(Game game, Entity target) {
        Hex hex = (target.getPosition() == null) ? null : game.getHex(target.getPosition(), target.getBoardId());
        return (target.getAltitude() <= 1) && (hex != null)
              && (hex.containsTerrain(Terrains.WOODS) || hex.containsTerrain(Terrains.JUNGLE)
              || hex.containsTerrain(Terrains.BUILDING));
    }

    private static double opticsMultiplier(Entity observer) {
        return observer.isConventionalInfantry() ? INFANTRY_OPTICS : 1;
    }

    private static double visibilityMultiplier(Game game, Entity observer, boolean isIlluminated,
          boolean isThermalTarget) {
        PlanetaryConditions conditions = game.getPlanetaryConditions();
        Light light = conditions.getLight();
        double visibility = 1;
        if (!light.isDay()) {
            visibility = (light.isDusk() || observer.isUsingSearchlight()) ? REDUCED_VISIBILITY : POOR_VISIBILITY;
            if (isIlluminated) {
                visibility = ILLUMINATED_VISIBILITY;
            }
        }
        if (conditions.getFog().isFogHeavy()) {
            visibility = Math.min(visibility, POOR_VISIBILITY);
        } else if (conditions.getFog().isFogLight()) {
            visibility = Math.min(visibility, REDUCED_VISIBILITY);
        }
        if (isThermalTarget) {
            visibility = Math.max(visibility, THERMAL_MIN_VISIBILITY);
        }
        // Heat does not help against rain, snow, hail or sand
        boolean isClear = conditions.getWeather().isClear() && !conditions.isBlowingSandActive();
        return isClear ? visibility : Math.min(visibility, REDUCED_VISIBILITY);
    }

    // endregion

    // region Signatures

    /**
     * What a unit did in the last round shows until the end of the movement phase, so that it can be spotted by units
     * that move up to it.
     */
    private static boolean isLastRoundStillVisible(Game game) {
        return game.getPhase().isBefore(GamePhase.OFFBOARD);
    }

    private static boolean isRecent(Game game, int round) {
        int currentRound = game.getRoundCount();
        return (round > 0)
              && ((round == currentRound) || ((round == currentRound - 1) && isLastRoundStillVisible(game)));
    }

    private static boolean hasFired(Game game, Entity target) {
        return !target.isShutDown()
              && (isRecent(game, target.getLastRoundFired()) || isRecent(game, target.getLastRoundFiredSmallArms()));
    }

    private static MovementSignature movementSignature(Game game, Entity target) {
        MovementSignature current = movementSignature(target.moved);
        MovementSignature last = isLastRoundStillVisible(game)
              ? movementSignature(target.movedLastRound) : MovementSignature.NONE;
        return (current.compareTo(last) >= 0) ? current : last;
    }

    private static MovementSignature movementSignature(@Nullable EntityMovementType movement) {
        return switch (movement) {
            case MOVE_WALK, MOVE_VTOL_WALK, MOVE_SUBMARINE_WALK, MOVE_CAREFUL_STAND -> MovementSignature.WALK;
            case MOVE_RUN, MOVE_SPRINT, MOVE_VTOL_RUN, MOVE_VTOL_SPRINT, MOVE_SUBMARINE_RUN, MOVE_SKID ->
                  MovementSignature.RUN;
            case MOVE_JUMP -> MovementSignature.JUMP;
            case null, default -> MovementSignature.NONE;
        };
    }

    /**
     * Records that a unit fired a weapon, which makes the unit easier to spot until the next movement phase is over.
     *
     * @param game    the current game
     * @param shooter the unit that fired
     * @param weapon  the weapon it fired
     */
    public static void recordWeaponFire(Game game, Entity shooter, @Nullable WeaponMounted weapon) {
        if (weapon != null) {
            shooter.markWeaponFired(game.getRoundCount(), signatureOf(weapon), isMissileLauncher(weapon));
        }
    }

    static WeaponSignature signatureOf(WeaponMounted weapon) {
        WeaponType type = weapon.getType();
        if (!weapon.getBayWeapons().isEmpty()) {
            return weapon.getBayWeapons().stream()
                  .map(VisualSpottingRules::signatureOf)
                  .max(WeaponSignature::compareTo)
                  .orElse(WeaponSignature.STANDARD);
        } else if (type.hasFlag(WeaponType.F_TAG)) {
            return WeaponSignature.NONE;
        } else if (type instanceof InfantryWeapon) {
            return WeaponSignature.SMALL_ARMS;
        }
        boolean isHeavyFlamer = (type instanceof CLHeavyFlamer) || (type instanceof ISHeavyFlamer)
              || (type instanceof CLBAFlamerHeavy);
        boolean isHeavyLauncher = isMissileLauncher(weapon)
              && (firesShortRangeMissiles(weapon) || (type.getRackSize() >= HEAVY_MISSILE_RACK_SIZE));
        return (type.hasFlag(WeaponType.F_PPC) || isHeavyFlamer || isHeavyLauncher)
              ? WeaponSignature.HEAVY : WeaponSignature.STANDARD;
    }

    private static boolean isMissileLauncher(WeaponMounted weapon) {
        return weapon.getType().hasFlag(WeaponType.F_MISSILE)
              || weapon.getBayWeapons().stream().anyMatch(VisualSpottingRules::isMissileLauncher);
    }

    private static boolean firesShortRangeMissiles(WeaponMounted weapon) {
        return switch (weapon.getType().getAmmoType()) {
            case SRM, SRM_STREAK, SRM_ADVANCED, SRM_PRIMITIVE, SRM_IMP, SRM_TORPEDO -> true;
            case MML -> {
                AmmoMounted ammo = weapon.getLinkedAmmo();
                yield (ammo != null) && !ammo.getType().hasFlag(AmmoType.F_MML_LRM);
            }
            case null, default -> false;
        };
    }

    /**
     * @param game   the current game
     * @param target the unit
     *
     * @return {@code true} if the unit is hot enough, or fired a weapon that is bright enough, to show through woods
     */
    static boolean isThermallyVisible(Game game, Entity target) {
        return !target.isShutDown()
              && ((target.heat >= THERMAL_HEAT) || isRecent(game, target.getLastRoundFiredHeavy()));
    }

    // endregion

    // region Identification

    /** @return the part of the visual range within which the observer fully identifies the target */
    static double fullIdFraction(Entity observer, Entity target) {
        boolean hasProbe = observer.hasBAP(false);
        if (!hasProbe && !observer.hasTargComp()) {
            return FULL_ID_FRACTION;
        }
        if ((observer.getPosition() != null) && (target.getPosition() != null)
              && ComputeECM.isAffectedByECM(observer, observer.getPosition(), target.getPosition())) {
            return FULL_ID_FRACTION;
        }
        return hasProbe ? PROBE_ID_FRACTION : TARGETING_COMPUTER_ID_FRACTION;
    }

    /**
     * Finds what a unit learns about a target by looking at it, including what the other units of its C3 network see
     * and what a TAG or a NARC pod reveals. Sensors do not count. Only call this when
     * {@link #appliesTo(Game, Entity, Targetable)} is {@code true}.
     *
     * @param game     the current game
     * @param observer the unit looking for the target
     * @param target   the unit to be seen
     * @param los      the line of sight from the observer to the target, or {@code null} to calculate it
     *
     * @return what the observer knows
     */
    public static Identification identify(Game game, Entity observer, Entity target, @Nullable LosEffects los) {
        if (target.isOffBoard()) {
            return Identification.NONE;
        }
        Identification best = identifyAlone(game, observer, target, los);
        if ((best != Identification.FULL) && observer.hasAnyC3System()) {
            for (Entity member : game.getC3NetworkMembers(observer)) {
                if (!member.equals(observer) && appliesTo(game, member, target)) {
                    Identification seenByMember = identifyAlone(game, member, target, null);
                    if (seenByMember.compareTo(best) > 0) {
                        best = seenByMember;
                    }
                }
                if (best == Identification.FULL) {
                    break;
                }
            }
        }
        return best;
    }

    /**
     * @param game       the current game
     * @param attacker   the unit that fires
     * @param target     the target
     * @param isIndirect {@code true} for indirect fire, for which it is enough that any friend sees the target
     * @param los        the line of sight from the attacker or the spotter to the target
     *
     * @return the to-hit modifier for firing at a target that nobody sees and that only shows on sensors
     */
    public static int sensorLockModifier(Game game, Entity attacker, Targetable target, boolean isIndirect,
          LosEffects los) {
        if (!appliesTo(game, attacker, target) || !target.isEnemyOf(attacker)) {
            return 0;
        }
        Entity unit = (Entity) target;
        boolean isSeen = (isIndirect && unit.isVisualContact(attacker.getOwner()))
              || Compute.inVisualRange(game, los, attacker, unit)
              || (identify(game, attacker, unit, isIndirect ? null : los) != Identification.NONE);
        return isSeen ? 0 : SENSOR_LOCK_MODIFIER;
    }

    private static Identification identifyAlone(Game game, Entity observer, Entity target, @Nullable LosEffects los) {
        if (observer.isOffBoard() || (observer.getPosition() == null) || (target.getPosition() == null)
              || (observer.getCrew() == null) || !observer.getCrew().isActive() || AirProxyRules.isBlind(observer)) {
            return Identification.NONE;
        }
        if (isMarkedFor(game, observer, target) || isShutDownInProbeRange(game, observer, target)) {
            return Identification.FULL;
        }
        LosEffects sight = (los == null) ? LosEffects.calculateLOS(game, observer, target) : los;
        if (!sight.canSee() || !Compute.inVisualRange(game, sight, observer, target)) {
            return Identification.NONE;
        }
        return Compute.inFullIdRange(game, sight, observer, target) ? Identification.FULL : Identification.CONTACT;
    }

    /** @return {@code true} if the observer's side has marked the target with a TAG, a NARC or an iNARC homing pod */
    private static boolean isMarkedFor(Game game, Entity observer, Entity target) {
        Entity tagger = (target.getTaggedBy() == Entity.NONE) ? null : game.getEntity(target.getTaggedBy());
        if ((tagger != null) && !tagger.isEnemyOf(observer)) {
            return true;
        }
        Player owner = observer.getOwner();
        // Players without a team are not on the same side, but all have the same team number
        if ((owner == null) || (owner.getTeam() == Player.TEAM_NONE) || (owner.getTeam() == Player.TEAM_UNASSIGNED)) {
            return false;
        }
        return (target.isNarcedBy(owner.getTeam()) || target.isINarcedBy(owner.getTeam()))
              && !ComputeECM.isAffectedByECM(observer, target.getPosition(), target.getPosition());
    }

    private static boolean isShutDownInProbeRange(Game game, Entity observer, Entity target) {
        return target.isShutDown() && observer.hasBAP() && game.onTheSameBoard(observer, target)
              && (observer.getPosition().distance(target.getPosition()) <= observer.getBAPRange());
    }

    // endregion

    // region Woods and seismic sensors

    /**
     * A hot unit, or one that fired a very visible weapon, shows through one level of woods. This never helps against
     * hills, buildings, ultra-heavy woods or smoke, and heavy smoke or several hexes of smoke hide the glow.
     *
     * @param game   the current game
     * @param target the target at the end of the line of sight
     * @param los    the line of sight, with all intervening terrain counted
     *
     * @return by how much the density of the woods is reduced when deciding if they block the line of sight, 0 or 1
     */
    public static int thermalWoodsReduction(Game game, @Nullable Targetable target, LosEffects los) {
        boolean hasWoods = (los.getLightWoods() + los.getHeavyWoods()) > 0;
        boolean isMasked = (los.getUltraWoods() > 0) || (los.getHeavySmoke() > 0) || (los.getLightSmoke() > 1);
        return (hasWoods && !isMasked && (target instanceof Entity entity) && isActive(game)
              && isOnGroundMap(game, entity) && isThermallyVisible(game, entity)) ? 1 : 0;
    }

    /**
     * @param game   the current game
     * @param target the unit to be detected
     *
     * @return the distance at which a seismic sensor can detect the target at best
     */
    public static int seismicRange(Game game, Entity target) {
        if (target.isShutDown() || target.isAirborne() || (target.getElevation() > 0)) {
            return 0;
        }
        if (isRecent(game, target.getLastRoundFiredMissiles())) {
            return SEISMIC_JUMP_OR_MISSILE_RANGE;
        }
        return switch (movementSignature(game, target)) {
            case NONE -> SEISMIC_STATIONARY_RANGE;
            case WALK -> SEISMIC_WALK_RANGE;
            case RUN -> SEISMIC_RUN_RANGE;
            case JUMP -> SEISMIC_JUMP_OR_MISSILE_RANGE;
        };
    }

    // endregion
}
