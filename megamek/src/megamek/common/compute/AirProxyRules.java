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

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import megamek.client.ui.Messages;
import megamek.common.TagInfo;
import megamek.common.ToHitData;
import jakarta.annotation.Nullable;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.board.Coords;
import megamek.common.compute.scatter.Scatter;
import megamek.common.enums.AirAttackMode;
import megamek.common.equipment.WeaponMounted;
import megamek.common.equipment.WeaponType;
import megamek.common.game.Game;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Entity;
import megamek.common.units.Targetable;
import megamek.common.units.VTOL;

/**
 * Rules for AirProxy units: stationary VTOLs that stand in on the ground map for aircraft that fly on a separate low
 * altitude map. Each low altitude hex is a cluster of ground hexes and the proxy hovers over the center hex of its
 * cluster. None of these rules affect any other unit.
 *
 * @see VTOL#isAirProxy()
 */
public final class AirProxyRules {

    /** The distance from the center hex of a cluster to its edge. */
    public static final int CLUSTER_RADIUS = 8;

    /** The most bomb points that a proxy can carry, which is the load of a 100-ton fighter. */
    public static final int MAX_BOMB_POINTS = 20;

    private static final int ATTACKER_MOVEMENT_MODIFIER = 2;

    // Attack modes
    private static final int MAX_STRAFING_HEXES = 5;
    private static final int STRAFE_MODIFIER = 4;
    private static final int STRIKE_MODIFIER = 2;
    private static final int DIVE_BOMB_MODIFIER = 2;
    private static final int TAG_BOMBING_MODIFIER = -2;
    /** Bombs dropped from above this altitude in altitude bombing scatter farther. */
    private static final int ACCURATE_BOMBING_ALTITUDE = 2;

    private AirProxyRules() {}

    public static boolean isAirProxy(@Nullable Targetable unit) {
        return (unit instanceof VTOL vtol) && vtol.isAirProxy();
    }

    /**
     * @param altitude the altitude of the aircraft on the low altitude map
     *
     * @return the elevation of its proxy on the ground map
     */
    public static int elevationForAltitude(int altitude) {
        return (2 * altitude) + 1;
    }

    /** The reverse of {@link #elevationForAltitude(int)}. */
    public static int altitudeForElevation(int elevation) {
        return Math.max(0, (elevation - 1) / 2);
    }

    /**
     * @return {@code true} if this is a proxy that is shut down and therefore neither sees nor detects anything
     */
    public static boolean isBlind(@Nullable Entity entity) {
        return isAirProxy(entity) && entity.isShutDown();
    }

    /**
     * @return {@code true} if an attack between these two is measured with {@link #effectiveDistance}: one is a proxy
     *       and the other is neither a proxy nor an airborne aerospace unit
     */
    public static boolean usesProxyDistance(Targetable attacker, Targetable target) {
        return (isAirProxy(attacker) != isAirProxy(target)) && !attacker.isAirborne() && !target.isAirborne();
    }

    /**
     * Finds the range between a proxy and a unit on the ground map. The aircraft is somewhere over its cluster, so
     * only the difference in elevation counts for anything in the same cluster.
     *
     * @param horizontalDistance the distance in hexes
     *
     * @return the effective range
     */
    public static int effectiveDistance(int horizontalDistance, Targetable attacker, Targetable target) {
        int verticalDistance = Math.abs(attacker.getElevation() - target.getElevation());
        return verticalDistance + ((horizontalDistance <= CLUSTER_RADIUS) ? 0 : horizontalDistance);
    }

    /**
     * @return {@code true} if this is an attack by a proxy on a target on the ground, which uses
     *       {@link #attackerMovementModifier()} instead of the proxy's own movement
     */
    public static boolean isAirToGround(Entity attacker, @Nullable Targetable target) {
        return isAirProxy(attacker) && (target != null) && isOnGround(target);
    }

    public static ToHitData attackerMovementModifier() {
        ToHitData toHit = new ToHitData();
        toHit.addModifier(ATTACKER_MOVEMENT_MODIFIER, Messages.getString("WeaponAttackAction.AirProxyAirToGround"));
        return toHit;
    }

    /**
     * Adds the angle of attack modifier when a unit on the ground attacks a proxy.
     *
     * @param toHit the to-hit data, with the side of the target already set
     */
    public static void addAngleOfAttackModifier(ToHitData toHit, Entity attacker, @Nullable Targetable target) {
        if (!isAirProxy(target) || !isOnGround(attacker)) {
            return;
        }
        switch (toHit.getSideTable()) {
            case ToHitData.SIDE_FRONT ->
                  toHit.addModifier(1, Messages.getString("WeaponAttackAction.AirProxyNose"));
            case ToHitData.SIDE_LEFT, ToHitData.SIDE_RIGHT ->
                  toHit.addModifier(2, Messages.getString("WeaponAttackAction.AirProxyWing"));
            default -> {
                // no modifier from behind
            }
        }
    }

    private static boolean isOnGround(Targetable unit) {
        return !isAirProxy(unit) && !unit.isAirborne() && !unit.isAirborneVTOLorWIGE();
    }

    // region Attack modes

    /** @return {@code true} if this is a proxy whose aircraft makes an attack run, see {@link AirAttackMode} */
    public static boolean isOnAttackRun(Entity attacker) {
        return isAirProxy(attacker) && (attacker.getAirAttackMode() != AirAttackMode.NONE);
    }

    /** VTOLs use the ground rules, so aircraft can attack them like other units on the ground map. */
    private static boolean isAttackRunTarget(Targetable target) {
        return !isAirProxy(target) && !target.isAirborne();
    }

    private static boolean isInCluster(Entity attacker, Targetable target) {
        return (attacker.getPosition() != null) && (target.getPosition() != null)
              && (attacker.getBoardId() == target.getBoardId())
              && (attacker.getPosition().distance(target.getPosition()) <= CLUSTER_RADIUS);
    }

    /** @return {@code true} if an attack run on this target always counts as short range */
    public static boolean isAtShortRange(Entity attacker, Targetable target) {
        return isOnAttackRun(attacker) && isAttackRunTarget(target) && isInCluster(attacker, target);
    }

    private static boolean isBombAttack(@Nullable WeaponType weaponType) {
        return (weaponType != null) && weaponType.hasAnyFlag(WeaponType.F_DIVE_BOMB, WeaponType.F_ALT_BOMB);
    }

    /**
     * @return {@code true} if a proxy drops bombs with this attack. The aircraft flies over the target, so the hex of
     *       the proxy does not matter for the line of sight and the firing arc.
     */
    public static boolean isBombRun(Entity attacker, @Nullable WeaponType weaponType) {
        return isOnAttackRun(attacker) && isBombAttack(weaponType);
    }

    /**
     * Checks the rules of the attack mode that a proxy is in.
     *
     * @return the reason why the attack is not possible, or {@code null} if the attack mode permits it
     */
    public static @Nullable String attackModeForbids(Game game, Entity attacker, Targetable target,
          @Nullable WeaponMounted weapon) {
        if (!isAirProxy(attacker) || (weapon == null)) {
            return null;
        }
        AirAttackMode mode = attacker.getAirAttackMode();
        WeaponType weaponType = weapon.getType();
        if (mode == AirAttackMode.NONE) {
            return isBombAttack(weaponType) ? Messages.getString("AirAttackMode.needsBombingMode") : null;
        }
        if (!isAttackRunTarget(target)) {
            return Messages.getString("AirAttackMode.groundTargetsOnly");
        }
        if (!mode.isAllowedAt(attacker.getElevation())) {
            return mode.describeLimits();
        }
        // TAG only marks the target, for example for the bombs that follow
        if (!weaponType.hasFlag(WeaponType.F_TAG)) {
            String reason = weaponForbiddenIn(game, mode, weapon);
            if (reason != null) {
                return reason;
            }
        }
        if (isBombAttack(weaponType) && !isInCluster(attacker, target)) {
            return Messages.getString("AirAttackMode.bombsInClusterOnly");
        }
        boolean isSingleTarget = (mode == AirAttackMode.STRIKE) || (mode == AirAttackMode.DIVE_BOMB);
        if (isSingleTarget && declaredAttacks(game, attacker).findFirst()
              .filter(first -> (first.getTargetId() != target.getId())
                    || (first.getTargetType() != target.getTargetType()))
              .isPresent()) {
            return Messages.getString("WeaponAttackAction.CantSplitFire");
        }
        return null;
    }

    private static @Nullable String weaponForbiddenIn(Game game, AirAttackMode mode, WeaponMounted weapon) {
        WeaponType weaponType = weapon.getType();
        boolean isRightWeapon = switch (mode) {
            case DIVE_BOMB -> weaponType.hasFlag(WeaponType.F_DIVE_BOMB);
            case ALTITUDE_BOMB -> weaponType.hasFlag(WeaponType.F_ALT_BOMB);
            default -> !isBombAttack(weaponType);
        };
        if (!isRightWeapon) {
            return Messages.getString("AirAttackMode.wrongWeapon", mode.getDisplayName());
        }
        if (mode != AirAttackMode.STRAFE) {
            return null;
        }
        // The same weapons as for aircraft that strafe on the ground map
        if (CombinedArmsRules.usesStrafingWeaponRule(game)) {
            return CombinedArmsRules.isStrafingWeapon(weapon) ? null
                  : Messages.getString("WeaponAttackAction.StrafeBurstWeaponsOnly");
        }
        boolean isDirectFireEnergy = weaponType.hasFlag(WeaponType.F_FLAMER)
              || (weaponType.hasFlag(WeaponType.F_DIRECT_FIRE)
              && weaponType.hasAnyFlag(WeaponType.F_LASER, WeaponType.F_PPC));
        return isDirectFireEnergy ? null : Messages.getString("WeaponAttackAction.StrafeDirectEnergyOnly");
    }

    private static Stream<WeaponAttackAction> declaredAttacks(Game game, Entity attacker) {
        return game.getActionsVector().stream()
              .filter(action -> action.getEntityId() == attacker.getId())
              .filter(WeaponAttackAction.class::isInstance)
              .map(WeaponAttackAction.class::cast);
    }

    public static boolean hasDeclaredAttack(Game game, Entity attacker) {
        return declaredAttacks(game, attacker).findAny().isPresent();
    }

    /**
     * @return the modifier for the attack mode. It replaces the modifier for the attacker's movement.
     */
    static ToHitData attackRunModifier(Game game, Entity attacker, Targetable target) {
        AirAttackMode mode = attacker.getAirAttackMode();
        int modifier = switch (mode) {
            case STRAFE -> STRAFE_MODIFIER;
            case STRIKE -> STRIKE_MODIFIER;
            case DIVE_BOMB -> DIVE_BOMB_MODIFIER;
            case ALTITUDE_BOMB -> attacker.getLowAltitudeLevel();
            case NONE -> 0;
        };
        ToHitData toHit = new ToHitData();
        toHit.addModifier(modifier, Messages.getString("AirAttackMode.modifier." + mode.name()));
        // As for aircraft on the ground map, CO p.75
        if (attacker.hasAbility(OptionsConstants.GUNNERY_GOLDEN_GOOSE)) {
            if (mode.isBombing()) {
                toHit.addModifier(-2, Messages.getString("WeaponAttackAction.GoldenGoose"));
            } else if (mode == AirAttackMode.STRIKE) {
                toHit.addModifier(-1, Messages.getString("WeaponAttackAction.GoldenGoose"));
            }
        }
        if (mode.isBombing() && isMarkedWithTag(game, attacker, target)) {
            toHit.addModifier(TAG_BOMBING_MODIFIER, Messages.getString("AirAttackMode.modifier.tag"));
        }
        return toHit;
    }

    /** @return {@code true} if a friend hit the target, its hex or a unit in its hex with TAG this turn */
    private static boolean isMarkedWithTag(Game game, Entity attacker, Targetable target) {
        for (TagInfo tag : game.getTagInfo()) {
            if (!tag.missed && Compute.isFriendlyTagger(attacker, tag.attackerId, game)
                  && (target.getPosition() != null) && target.getPosition().equals(tag.target.getPosition())
                  && (target.getBoardId() == tag.target.getBoardId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return {@code true} if all targets of a strafing or altitude bombing run are in a straight line in the cluster,
     *       so that there are no modifiers for secondary targets. A strafing run is up to 5 hexes long.
     */
    static boolean ignoresSecondaryTargets(Game game, Entity attacker, Targetable target) {
        if (!isOnAttackRun(attacker)) {
            return false;
        }
        int maxHexes = switch (attacker.getAirAttackMode()) {
            case STRAFE -> MAX_STRAFING_HEXES;
            case ALTITUDE_BOMB -> (2 * CLUSTER_RADIUS) + 1;
            default -> 0;
        };
        Set<Coords> hexes = new HashSet<>();
        for (Targetable other : Stream.concat(Stream.of(target),
              declaredAttacks(game, attacker).map(attack -> attack.getTarget(game))).toList()) {
            // In a double-blind game the client may not know a target any more
            if (other == null) {
                continue;
            }
            if (!isInCluster(attacker, other)) {
                return false;
            }
            hexes.add(other.getPosition());
        }
        return isInLine(hexes, maxHexes);
    }

    /** @return {@code true} if a straight line of the given length can cover all the hexes */
    private static boolean isInLine(Set<Coords> hexes, int maxHexes) {
        for (Coords start : hexes) {
            for (int direction = 0; direction < 6; direction++) {
                Set<Coords> line = new HashSet<>();
                for (int distance = 0; distance < maxHexes; distance++) {
                    line.add(start.translated(direction, distance));
                }
                if (line.containsAll(hexes)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Finds where a bomb lands that missed: 1d6 hexes away in a random direction. In altitude bombing each altitude
     * level above 2 adds a hex.
     *
     * @param target    the hex that the bomb was aimed at
     * @param reduction the hexes to subtract for the abilities of the pilot
     */
    public static Coords scatterBomb(Entity attacker, Coords target, int reduction) {
        int distance = Compute.d6(1) - reduction;
        if (attacker.getAirAttackMode() == AirAttackMode.ALTITUDE_BOMB) {
            distance += Math.max(0, attacker.getLowAltitudeLevel() - ACCURATE_BOMBING_ALTITUDE);
        }
        return Scatter.omnidirectional(target, Math.max(0, distance)).landing();
    }

    /** @return the elevation of a proxy after its attack run, which never takes it below altitude 1 */
    public static int elevationAfterAttack(Entity proxy) {
        int elevation = proxy.getElevation();
        int loss = proxy.hasMadeAirAttack() ? 2 * proxy.getAirAttackMode().getAltitudeLoss() : 0;
        return Math.min(elevation, Math.max(elevationForAltitude(1), elevation - loss));
    }

    // endregion
}
