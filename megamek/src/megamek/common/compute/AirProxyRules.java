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

import megamek.client.ui.Messages;
import megamek.common.ToHitData;
import jakarta.annotation.Nullable;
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

    private static final int ATTACKER_MOVEMENT_MODIFIER = 2;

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
}
