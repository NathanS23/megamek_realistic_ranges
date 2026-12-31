/*
 * Copyright (c) 2004 - Ben Mazur (bmazur@sev.org).
 * Copyright (C) 2007-2026 The MegaMek Team. All Rights Reserved.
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
package megamek.common.weapons.handlers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Vector;
import java.util.regex.Pattern;

import jakarta.annotation.Nullable;
import megamek.client.ui.Messages;
import megamek.common.Hex;
import megamek.common.HexTarget;
import megamek.common.RangeType;
import megamek.common.Report;
import megamek.common.ToHitData;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.board.CubeCoords;
import megamek.common.compute.CombinedArmsRules;
import megamek.common.compute.Compute;
import megamek.common.enums.GamePhase;
import megamek.common.equipment.Mounted;
import megamek.common.game.Game;
import megamek.common.options.OptionsConstants;
import megamek.common.rolls.TargetRoll;
import megamek.common.units.Entity;
import megamek.common.units.IBuilding;
import megamek.common.units.Targetable;
import megamek.common.units.Terrains;
import megamek.common.weapons.Weapon;
import megamek.common.weapons.handlers.lrm.LRMSwarmHandler;
import megamek.common.weapons.handlers.mekMortar.MekMortarAntiPersonnelHandler;
import megamek.common.weapons.handlers.mekMortar.MekMortarHandler;
import megamek.common.weapons.infantry.InfantryDisposableWeaponHandler;

/**
 * Follows the shots of an attack that did not hit its target (house rules). They go once through a list of other units:
 * first those in the target's hex in random order, then those on the line of fire in front of the target if the attack
 * missed, and then those behind it. All of these attacks use the to-hit roll of the original attack. What is left at the
 * end can damage a building or woods.
 * <p>
 * This runs after the original attack is resolved and works the same way for every weapon. The handler of the weapon
 * only says how many shots it fired and resolves the damage of each hit.
 */
final class StrayShots {

    /** Enough extra ammo to create an attack handler, which uses up ammo. The ammo is put back afterwards. */
    private static final int SPARE_SHOTS = 20;

    /** These do not fire shots that can fly on, or already have their own rule for shots that miss. */
    private static final List<Class<? extends WeaponHandler>> EXCLUDED_HANDLERS = List.of(
          BayWeaponHandler.class, BombAttackHandler.class, SpaceBombAttackHandler.class, MicroBombHandler.class,
          LRMSwarmHandler.class, NarcHandler.class, NarcExplosiveHandler.class, TAGHandler.class,
          SwarmAttackHandler.class, SwarmWeaponAttackHandler.class, StopSwarmAttackHandler.class,
          LegAttackHandler.class, BPodHandler.class, PopUpMineLauncherHandler.class, FireExtinguisherHandler.class,
          FirefightingSupportHandler.class, FluidGunCoolHandler.class, VehicleFlamerCoolHandler.class,
          ScreenLauncherHandler.class, InfantryDisposableWeaponHandler.class);

    private final WeaponHandler attack;
    private final Game game;
    private final Entity attacker;
    private final Targetable target;

    private StrayShots(WeaponHandler attack) {
        this.attack = attack;
        game = attack.game;
        attacker = attack.attackingEntity;
        target = attack.target;
    }

    /**
     * Resolves the shots of an attack that did not hit its target. Does nothing if the rules are off or do not cover
     * the attack.
     *
     * @param attack     the original attack, after its damage has been applied
     * @param isMiss     {@code true} if the attack missed completely
     * @param shotsOnHit how many shots hit the target; not used for a miss
     */
    static void resolve(WeaponHandler attack, GamePhase phase, Vector<Report> reports, boolean isMiss,
          int shotsOnHit) {
        Game game = attack.game;
        if (!(isMiss ? CombinedArmsRules.usesStrayShots(game) : CombinedArmsRules.usesClusterSpillover(game))
              || !isCovered(attack)) {
            return;
        }
        int shotsFired = attack.getShotsFired();
        int shotsLeft = isMiss ? shotsFired : (shotsFired - shotsOnTarget(attack, shotsFired, shotsOnHit));
        if (shotsLeft > 0) {
            new StrayShots(attack).walk(phase, reports, isMiss, shotsLeft);
        }
    }

    private static boolean isCovered(WeaponHandler attack) {
        WeaponAttackAction action = attack.weaponAttackAction;
        Entity attacker = attack.attackingEntity;
        return (attack.target instanceof Entity)
              && (attack.target.getPosition() != null)
              && (attacker.getPosition() != null)
              && (attack.parentBayHandler == null)
              && (attack.numWeapons <= 1)
              && (attack.toHit.getValue() != TargetRoll.AUTOMATIC_FAIL)
              && !attack.weaponType.isCapital()
              && !attack.weaponType.isSubCapital()
              && !attacker.isSpaceborne()
              && !attacker.usesWeaponBays()
              && !attacker.isCapitalFighter()
              && (attacker.getSwarmTargetId() != attack.target.getId())
              && !action.isNemesisConfused()
              && !action.isStrafing()
              && !action.isAirToAir(attack.game)
              && attack.canGoAstray()
              && EXCLUDED_HANDLERS.stream().noneMatch(excluded -> excluded.isInstance(attack));
    }

    /** Conventional infantry takes the damage of a salvo in one lump, so the cluster table says how much of it hit. */
    private static int shotsOnTarget(WeaponHandler attack, int shots, int hits) {
        if (shots <= 1) {
            return shots;
        }
        if (attack.target.isConventionalInfantry() && attack.hitsInfantryInOneLump()) {
            return attack.allShotsHit() ? shots : Compute.missilesHit(shots, attack.getClusterModifiers(true));
        }
        return Math.clamp(hits, 0, shots);
    }

    private void walk(GamePhase phase, Vector<Report> reports, boolean isMiss, int shots) {
        List<Coords> hexesBehind = hexesBehindTarget();
        int modifier = isMiss ? CombinedArmsRules.primaryMissModifier(game)
              : CombinedArmsRules.clusterSpilloverModifier(game);
        int shotsLeft = shots;
        for (Entity candidate : candidates(isMiss, hexesBehind)) {
            shotsLeft -= attackCandidate(candidate, phase, reports, shotsLeft, modifier);
            if (shotsLeft <= 0) {
                return;
            }
        }
        if (CombinedArmsRules.usesStrayShots(game)) {
            hitTerrain(reports, hexesBehind, shotsLeft);
        }
    }

    // region Candidates

    /** @return The units that the shots can reach, each of them once and never the original target */
    private List<Entity> candidates(boolean isMiss, List<Coords> hexesBehind) {
        List<Entity> candidates = new ArrayList<>();
        for (Entity entity : unitsIn(target.getPosition())) {
            if (isAtSameHeight(entity)) {
                candidates.add(entity);
            }
        }
        if (isMiss) {
            for (Coords hex : hexesBeforeTarget()) {
                candidates.addAll(unitsIn(hex));
            }
        }
        for (Coords hex : hexesBehind) {
            candidates.addAll(unitsIn(hex));
        }
        return candidates;
    }

    /** @return The units in the hex that can be hit, in random order */
    private List<Entity> unitsIn(Coords hex) {
        List<Entity> inOrder = new ArrayList<>(game.getEntitiesVector(hex, target.getBoardId()));
        inOrder.removeIf(entity -> entity.equals(target)
              || entity.equals(attacker)
              || entity.isDestroyed()
              || entity.isDoomed()
              || (entity.getSwarmTargetId() != Entity.NONE)
              || !isInSameLayer(entity));
        List<Entity> shuffled = new ArrayList<>();
        while (!inOrder.isEmpty()) {
            shuffled.add(inOrder.remove(Compute.randomInt(inOrder.size())));
        }
        return shuffled;
    }

    private boolean isInSameLayer(Entity entity) {
        return (entity.isAirborne() == target.isAirborne())
              && (entity.isAirborneVTOLorWIGE() == target.isAirborneVTOLorWIGE());
    }

    /** Keeps shots at one floor of a building, or at a hovering VTOL, away from units far above or below. */
    private boolean isAtSameHeight(Entity entity) {
        return target.isAirborne()
              || ((entity.getElevation() <= (target.relHeight() + 1))
              && (target.getElevation() <= (entity.relHeight() + 1)));
    }

    /** Indirect fire comes down on the target, so it passes over the units in front of it and behind it. */
    private boolean fliesInStraightLine() {
        boolean isIndirect = attack.weapon.hasModes() && attack.weapon.curMode().isIndirect();
        return !isIndirect
              && !(attack instanceof MekMortarHandler)
              && !(attack instanceof MekMortarAntiPersonnelHandler)
              && (attacker.getBoardId() == target.getBoardId())
              && !attacker.getPosition().equals(target.getPosition());
    }

    private List<Coords> hexesBeforeTarget() {
        List<Coords> hexes = new ArrayList<>();
        if (fliesInStraightLine()) {
            hexes.addAll(Coords.intervening(attacker.getPosition(), target.getPosition()));
            hexes.remove(attacker.getPosition());
            hexes.remove(target.getPosition());
            Collections.reverse(hexes);
        }
        return hexes;
    }

    private List<Coords> hexesBehindTarget() {
        List<Coords> hexes = new ArrayList<>();
        Board board = game.getBoard(target.getBoardId());
        if (!fliesInStraightLine() || (board == null)) {
            return hexes;
        }
        CubeCoords start = attacker.getPosition().toCube();
        CubeCoords line = target.getPosition().toCube().subtract(start);
        int targetDistance = attacker.getPosition().distance(target.getPosition());
        for (int distance = targetDistance + 1; distance <= maximumRange(); distance++) {
            double scale = (double) distance / targetDistance;
            Coords hex = start.add(new CubeCoords(line.q() * scale, line.r() * scale, line.s() * scale))
                  .roundToNearestHex().toOffset();
            if (!board.contains(hex)) {
                break;
            }
            hexes.add(hex);
        }
        return hexes;
    }

    private int maximumRange() {
        int[] ranges = attack.weaponType.getRanges(attack.weapon);
        return game.getOptions().booleanOption(OptionsConstants.ADVANCED_COMBAT_TAC_OPS_RANGE)
              ? ranges[RangeType.RANGE_EXTREME] : ranges[RangeType.RANGE_LONG];
    }

    // endregion

    // region Attacks on other units

    /** @return How many shots hit the candidate */
    private int attackCandidate(Entity candidate, GamePhase phase, Vector<Report> reports, int shotsLeft,
          int modifier) {
        WeaponHandler strayAttack = createAttack(candidate, modifier);
        if (strayAttack == null) {
            return 0;
        }
        strayAttack.setStrayShots(shotsLeft);
        strayAttack.continueFrom(attack);
        // The same dice as the original attack
        strayAttack.roll = attack.roll;
        if (candidate.isConventionalInfantry() && strayAttack.hitsInfantryInOneLump()) {
            // The damage of the lump depends on how many of the shots hit
            strayAttack.setStrayShots(Math.max(1, shotsOnTarget(strayAttack, shotsLeft, shotsLeft)));
        }
        report(reports, 3427, shotsLeft, null);
        strayAttack.handle(phase, reports);
        return strayAttack.getStrayShotsOnTarget();
    }

    /**
     * Creates the attack on another unit. The shots are already in flight, so this uses no ammo and leaves the state of
     * the weapon unchanged.
     *
     * @return the new attack, or null if the unit cannot be attacked
     */
    private @Nullable WeaponHandler createAttack(Entity candidate, int modifier) {
        WeaponAttackAction original = attack.weaponAttackAction;
        WeaponAttackAction action = new WeaponAttackAction(original.getEntityId(), candidate.getId(),
              original.getWeaponId());
        action.setAmmoId(original.getAmmoId());
        action.setAmmoMunitionType(original.getAmmoMunitionType());
        action.setAmmoCarrier(original.getAmmoCarrier());

        Mounted<?> weapon = attack.weapon;
        Mounted<?> linkedAmmo = weapon.getLinked();
        Mounted<?> ammo = (attack instanceof AmmoWeaponHandler ammoAttack) ? ammoAttack.ammo : linkedAmmo;
        Mounted<?> nextAmmo = (ammo == null) ? null : ammo.getLinked();
        int shotsLeft = (ammo == null) ? 0 : ammo.getBaseShotsLeft();
        boolean wasUsed = weapon.isUsedThisRound();
        boolean wasFired = weapon.isFired();
        try {
            if (ammo != null) {
                weapon.setLinked(ammo);
                ammo.setShotsLeft(shotsLeft + SPARE_SHOTS);
            }
            weapon.setUsedThisRound(false);
            weapon.setFired(false);
            attacker.setStrayShotsOrigin(target);
            ToHitData toHit = action.toHit(game);
            if ((toHit.getValue() == TargetRoll.IMPOSSIBLE) || (toHit.getValue() == TargetRoll.AUTOMATIC_FAIL)) {
                return null;
            }
            // The targeting computer was aimed at the original target
            toHit.removeModifier(Pattern.quote(Messages.getString("WeaponAttackAction.TComp")));
            if (modifier != 0) {
                toHit.addModifier(modifier, Messages.getString("WeaponAttackAction.StrayShot"));
            }
            return (((Weapon) weapon.getType()).getCorrectHandler(toHit, action, game, attack.gameManager)
                  instanceof WeaponHandler handler) ? handler : null;
        } finally {
            attacker.setStrayShotsOrigin(null);
            if (ammo != null) {
                ammo.setShotsLeft(shotsLeft);
                ammo.setLinked(nextAmmo);
                weapon.setLinked(linkedAmmo);
            }
            weapon.setUsedThisRound(wasUsed);
            weapon.setFired(wasFired);
        }
    }

    // endregion

    // region Terrain

    /**
     * Shots that hit no unit damage the first building that is high enough, in the target's hex or behind it. If there
     * is none, they damage woods or jungle in the target's hex.
     */
    private void hitTerrain(Vector<Report> reports, List<Coords> hexesBehind, int shotsLeft) {
        if (target.isAirborne() || target.isAirborneVTOLorWIGE()) {
            return;
        }
        List<Coords> path = new ArrayList<>();
        path.add(target.getPosition());
        path.addAll(hexesBehind);
        for (Coords hex : path) {
            IBuilding building = game.getBuildingAt(hex, target.getBoardId()).orElse(null);
            if ((building != null) && !building.equals(target) && reachesLineOfFire(hex)) {
                int damage = shotsLeft * damagePerShot(hex);
                if (damage > 0) {
                    report(reports, 3428, shotsLeft, hex);
                    Vector<Report> buildingReports = attack.gameManager.damageBuilding(building, damage, hex);
                    buildingReports.forEach(report -> report.subject = attack.subjectId);
                    reports.addAll(buildingReports);
                    Report.addNewline(reports);
                }
                return;
            }
        }

        Hex targetHex = game.getHex(target.getPosition(), target.getBoardId());
        if ((targetHex != null)
              && (targetHex.containsTerrain(Terrains.WOODS) || targetHex.containsTerrain(Terrains.JUNGLE))) {
            int damage = shotsLeft * damagePerShot(target.getPosition());
            if (damage > 0) {
                report(reports, 3429, shotsLeft, target.getPosition());
                reports.addAll(attack.gameManager.tryClearHex(target.getPosition(), target.getBoardId(), damage,
                      attack.subjectId));
                Report.addNewline(reports);
            }
        }
    }

    private boolean reachesLineOfFire(Coords coords) {
        Hex hex = game.getHex(coords, target.getBoardId());
        Hex targetHex = game.getHex(target.getPosition(), target.getBoardId());
        return (hex != null) && (targetHex != null)
              && ((hex.getLevel() + Math.max(0, hex.terrainLevel(Terrains.BLDG_ELEV)))
              > (targetHex.getLevel() + target.getElevation()));
    }

    /** @return The damage of one shot to terrain, without the effects that depend on the original target */
    private int damagePerShot(Coords hex) {
        boolean wasDirect = attack.bDirect;
        boolean wasGlancing = attack.bGlancing;
        boolean wasLowProfileGlancing = attack.bLowProfileGlancing;
        try {
            attack.bDirect = false;
            attack.bGlancing = false;
            attack.bLowProfileGlancing = false;
            attack.target = new HexTarget(hex, target.getBoardId(), Targetable.TYPE_HEX_CLEAR);
            return attack.calcDamagePerHit();
        } finally {
            attack.target = target;
            attack.bDirect = wasDirect;
            attack.bGlancing = wasGlancing;
            attack.bLowProfileGlancing = wasLowProfileGlancing;
        }
    }

    // endregion

    private void report(Vector<Report> reports, int messageId, int shots, @Nullable Coords hex) {
        Report report = new Report(messageId);
        report.subject = attack.subjectId;
        report.indent(2);
        report.add(shots);
        if (hex != null) {
            report.add(hex.getBoardNum());
        }
        reports.addElement(report);
    }
}
