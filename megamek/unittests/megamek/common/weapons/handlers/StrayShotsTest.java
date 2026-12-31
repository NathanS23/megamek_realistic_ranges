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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;

import java.util.List;
import java.util.Vector;

import megamek.common.GameBoardTestCase;
import megamek.common.Player;
import megamek.common.Report;
import megamek.common.ToHitData;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.battleArmor.BattleArmor;
import megamek.common.board.Coords;
import megamek.common.compute.Compute;
import megamek.common.enums.GamePhase;
import megamek.common.equipment.EquipmentType;
import megamek.common.equipment.WeaponMounted;
import megamek.common.equipment.WeaponType;
import megamek.common.game.Game;
import megamek.common.net.packets.Packet;
import megamek.common.options.OptionsConstants;
import megamek.common.rolls.Roll;
import megamek.common.units.BipedMek;
import megamek.common.units.ConvInfantry;
import megamek.common.units.Crew;
import megamek.common.units.CrewType;
import megamek.common.units.Entity;
import megamek.common.units.EntityMovementMode;
import megamek.common.units.Mek;
import megamek.common.units.Terrains;
import megamek.common.weapons.Weapon;
import megamek.server.totalWarfare.TWDamageManager;
import megamek.server.totalWarfare.TWGameManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;

/** Tests what happens to the shots of an attack that do not hit its target (house rules). */
class StrayShotsTest extends GameBoardTestCase {

    private static final int REPORT_SHOTS_HIT = 3325;
    private static final int REPORT_STRAY_SHOTS = 3427;
    private static final int REPORT_BUILDING = 3428;
    private static final int REPORT_VEGETATION = 3429;
    private static final int ALWAYS_HITS = 2;
    private static final int ALWAYS_MISSES = 13;

    private static final Coords ATTACKER_HEX = new Coords(3, 12);
    /** Indirect fire needs a hill in the way and a spotter who sees the target */
    private static final Coords INDIRECT_HEX = new Coords(3, 0);
    private static final Coords HILL_HEX = new Coords(3, 2);
    /** Close enough for weapons with a short range */
    private static final Coords CLOSE_HEX = new Coords(3, 7);
    private static final Coords HEX_IN_FRONT = new Coords(3, 7);
    private static final Coords TARGET_HEX = new Coords(3, 5);
    private static final Coords HEX_BEHIND = new Coords(3, 3);
    private static final Coords OTHER_HEX = new Coords(6, 5);
    private static final Coords BUILDING_HEX = new Coords(8, 3);
    private static final Coords HEX_BEFORE_BUILDING = new Coords(8, 5);
    private static final Coords WOODS_HEX = new Coords(0, 5);

    static {
        StringBuilder boardText = new StringBuilder("size 10 15\n");
        for (int y = 0; y < 15; y++) {
            for (int x = 0; x < 10; x++) {
                Coords coords = new Coords(x, y);
                String terrain = coords.equals(BUILDING_HEX) ? "building:2:0;bldg_elev:2;bldg_cf:90"
                      : coords.equals(WOODS_HEX) ? "woods:1;foliage_elev:2" : "";
                int level = coords.equals(HILL_HEX) ? 6 : 0;
                boardText.append(String.format("hex %02d%02d %d \"%s\" \"\"%n", x + 1, y + 1, level, terrain));
            }
        }
        initializeBoard("STRAY_SHOTS_BOARD", boardText.append("end").toString());
    }

    private TWGameManager gameManager;
    private Game game;

    @BeforeAll
    static void beforeAll() {
        EquipmentType.initializeTypes();
    }

    @BeforeEach
    void beforeEach() {
        gameManager = Mockito.spy(new TWGameManager());
        Mockito.doNothing().when(gameManager).send(any(Packet.class));
        Mockito.doNothing().when(gameManager).entityUpdate(anyInt(), any(), anyBoolean(), any());
        game = gameManager.getGame();
        gameManager.setDamageManager(new TWDamageManager(gameManager, game));
        game.setBoard(getBoard("STRAY_SHOTS_BOARD"));
        for (int id = 0; id < 2; id++) {
            Player player = new Player(id, "Player " + id);
            player.setTeam(id + 1);
            game.addPlayer(id, player);
        }
        set(OptionsConstants.BASE_FRIENDLY_FIRE, false);
        // A limb that is blown off would count as damage
        set(OptionsConstants.ADVANCED_COMBAT_NO_TAC, true);
    }

    // region Helpers

    /** Set for indirect fire: this unit spots every target. */
    private Entity spotter;

    private void set(String optionName, Object value) {
        game.getOptions().getOption(optionName).setValue(value);
    }

    private <T extends Entity> T deploy(T entity, int ownerId, Coords position) {
        entity.setGame(game);
        entity.setId(game.getNextEntityId());
        entity.setChassis(entity.getClass().getSimpleName());
        entity.setModel("" + entity.getId());
        entity.setCrew(new Crew((entity instanceof ConvInfantry) ? CrewType.INFANTRY_CREW : CrewType.SINGLE));
        entity.getCrew().setGunnery(4, 0);
        entity.setOwner(game.getPlayer(ownerId));
        game.addEntity(entity);
        entity.setPosition(position);
        entity.setDeployed(true);
        return entity;
    }

    private BipedMek mek(int ownerId, Coords position) {
        BipedMek mek = new BipedMek();
        mek.setWeight(50);
        mek.setOriginalWalkMP(4);
        for (int location = 0; location < mek.locations(); location++) {
            mek.initializeArmor(5000, location);
            mek.initializeInternal(20, location);
            if (mek.hasRearArmor(location)) {
                mek.initializeRearArmor(5000, location);
            }
        }
        return deploy(mek, ownerId, position);
    }

    private ConvInfantry squad(Coords position) {
        ConvInfantry squad = new ConvInfantry();
        squad.setMovementMode(EntityMovementMode.INF_LEG);
        squad.setSquadSize(10);
        squad.setSquadCount(3);
        squad.autoSetInternal();
        return deploy(squad, 1, position);
    }

    /** Four troopers with armor that no attack gets through */
    private BattleArmor battleArmor(int ownerId, Coords position) {
        BattleArmor squad = new BattleArmor();
        squad.setChassisType(BattleArmor.CHASSIS_TYPE_BIPED);
        squad.setSquadSize(4);
        squad.setMovementMode(EntityMovementMode.INF_LEG);
        squad.setOriginalWalkMP(1);
        squad.autoSetInternal();
        for (int trooper = 1; trooper <= 4; trooper++) {
            squad.initializeArmor(5000, trooper);
        }
        return deploy(squad, ownerId, position);
    }

    private WeaponMounted weapon(Entity attacker, String weaponName, String ammoName) throws Exception {
        EquipmentType type = EquipmentType.get(weaponName);
        assertNotNull(type, weaponName);
        int location = (attacker instanceof BattleArmor) ? BattleArmor.LOC_SQUAD : Mek.LOC_CENTER_TORSO;
        WeaponMounted weapon = (WeaponMounted) attacker.addEquipment(type, location);
        if (type.hasFlag(WeaponType.F_MGA)) {
            for (int gun = 0; gun < 4; gun++) {
                weapon.addWeaponToBay((WeaponMounted) attacker.addEquipment(EquipmentType.get("ISMG"), location));
            }
        }
        if (ammoName != null) {
            EquipmentType ammo = EquipmentType.get(ammoName);
            assertNotNull(ammo, ammoName);
            weapon.setLinked(attacker.addEquipment(ammo, location));
            weapon.getLinked().setShotsLeft(20);
        }
        return weapon;
    }

    /** Places an attacker who can use the weapon against a unit in the target hex, and sets the mode of the weapon. */
    private WeaponMounted readyWeapon(String weaponName, String ammoName, String mode) throws Exception {
        set(OptionsConstants.ADVANCED_COMBAT_TAC_OPS_RAPID_AC, true);
        set(OptionsConstants.BASE_INDIRECT_FIRE, true);
        EquipmentType type = EquipmentType.get(weaponName);
        assertNotNull(type, weaponName);
        ((Weapon) type).adaptToGameOptions(game.getOptions());
        Entity attacker;
        if (type.hasFlag(WeaponType.F_BA_WEAPON)) {
            attacker = battleArmor(0, CLOSE_HEX);
        } else if (type.hasFlag(WeaponType.F_MGA)) {
            attacker = mek(0, CLOSE_HEX);
        } else if ("Indirect".equals(mode)) {
            attacker = mek(0, INDIRECT_HEX);
            spotter = mek(0, ATTACKER_HEX);
        } else {
            attacker = mek(0, ATTACKER_HEX);
        }
        attacker.setFacing(("Indirect".equals(mode)) ? 3 : 0);
        attacker.setSecondaryFacing(attacker.getFacing());
        WeaponMounted weapon = weapon(attacker, weaponName, ammoName);
        if (mode != null) {
            weapon.setModeImmediately(mode);
            assertEquals(mode, weapon.curMode().getName());
        }
        return weapon;
    }

    private static Roll roll(int value) {
        Roll roll = Compute.rollD6(2);
        while (roll.getIntValue() != value) {
            roll = Compute.rollD6(2);
        }
        return roll;
    }

    private Vector<Report> fire(WeaponMounted weapon, Entity target, int toHit, int roll) {
        // Repeated head hits would kill the pilots, and units with a dead pilot are no longer attacked
        game.getEntitiesVector().forEach(entity -> {
            entity.getCrew().setHits(0, 0);
            entity.getCrew().setDoomed(false);
            entity.setDoomed(false);
        });
        if (spotter != null) {
            spotter.setSpotting(true);
            spotter.setSpotTargetId(target.getId());
        }
        Entity attacker = weapon.getEntity();
        WeaponAttackAction attack = new WeaponAttackAction(attacker.getId(), target.getId(),
              attacker.getEquipmentNum(weapon));
        // The server does this when the attack is declared
        attack.setOriginalTargetId(target.getId());
        attack.setOriginalTargetType(target.getTargetType());
        WeaponHandler handler = (WeaponHandler) ((Weapon) weapon.getType()).getCorrectHandler(
              new ToHitData(toHit, "test"), attack, game, gameManager);
        handler.roll = roll(roll);
        Vector<Report> reports = new Vector<>();
        handler.handle(GamePhase.FIRING, reports);
        return reports;
    }

    private int toHitNumber(WeaponMounted weapon, Entity target) {
        Entity attacker = weapon.getEntity();
        return new WeaponAttackAction(attacker.getId(), target.getId(), attacker.getEquipmentNum(weapon))
              .toHit(game).getValue();
    }

    private static int damage(BipedMek mek) {
        return mek.getTotalOArmor() - mek.getTotalArmor();
    }

    private static int casualties(ConvInfantry squad) {
        return (squad.isDestroyed() || squad.isDoomed()) ? 30 : 30 - Math.max(0, squad.getInternal(ConvInfantry.LOC_INFANTRY));
    }

    private static long count(Vector<Report> reports, int messageId) {
        return reports.stream().filter(report -> report.messageId == messageId).count();
    }

    private static int firstNumber(Vector<Report> reports, int messageId) {
        return reports.stream()
              .filter(report -> report.messageId == messageId)
              .findFirst()
              .map(report -> report.text().replaceAll("<[^>]*>|&nbsp;", "").replaceAll("^\\D*(\\d+).*$", "$1").trim())
              .map(Integer::parseInt)
              .orElse(0);
    }

    /** @return How many shots hit according to the report; weapons with a single shot do not report a number */
    private static int shotsOnTarget(Vector<Report> reports, int shots) {
        return (shots == 1) ? 1 : firstNumber(reports, REPORT_SHOTS_HIT);
    }

    // endregion

    // region Options

    @Test
    void bothRulesAreOnWithTheirStandardModifiers() {
        assertTrue(game.getOptions().booleanOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_CLUSTER_HEX_SPILLOVER));
        assertTrue(game.getOptions().booleanOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAY_SHOTS));
        assertEquals(1, game.getOptions().intOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_CLUSTER_SPILLOVER_MODIFIER));
        assertEquals(0, game.getOptions().intOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_PRIMARY_MISS_MODIFIER));
    }

    /** Fires at a unit often enough that some missiles are always left for another one in its hex. */
    private int damageToBystander(int toHit) throws Exception {
        BipedMek attacker = mek(0, ATTACKER_HEX);
        WeaponMounted lrm = weapon(attacker, "ISLRM20", "IS Ammo LRM-20");
        BipedMek target = mek(1, TARGET_HEX);
        BipedMek bystander = mek(1, TARGET_HEX);
        for (int i = 0; i < 20; i++) {
            lrm.getLinked().setShotsLeft(6);
            fire(lrm, target, toHit, 12);
        }
        return damage(bystander);
    }

    @Test
    void eachOptionCoversItsOwnCase() throws Exception {
        set(OptionsConstants.ADVANCED_COMBAT_HOUSE_CLUSTER_HEX_SPILLOVER, false);
        assertEquals(0, damageToBystander(ALWAYS_HITS), "leftover missiles vanish");
        assertTrue(damageToBystander(ALWAYS_MISSES) > 0);

        set(OptionsConstants.ADVANCED_COMBAT_HOUSE_CLUSTER_HEX_SPILLOVER, true);
        set(OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAY_SHOTS, false);
        assertTrue(damageToBystander(ALWAYS_HITS) > 0);
        assertEquals(0, damageToBystander(ALWAYS_MISSES), "missed missiles vanish");
    }

    @Test
    void theSameRollIsComparedWithEachUnitAndTheModifier() throws Exception {
        BipedMek attacker = mek(0, ATTACKER_HEX);
        WeaponMounted lrm = weapon(attacker, "ISLRM20", "IS Ammo LRM-20");
        BipedMek target = mek(1, TARGET_HEX);
        BipedMek bystander = mek(1, TARGET_HEX);
        int toHit = toHitNumber(lrm, bystander);

        fire(lrm, target, ALWAYS_MISSES, toHit - 1);
        assertEquals(0, damage(bystander));
        fire(lrm, target, ALWAYS_MISSES, toHit);
        assertTrue(damage(bystander) > 0, "no modifier after a miss");

        set(OptionsConstants.ADVANCED_COMBAT_HOUSE_PRIMARY_MISS_MODIFIER, 2);
        int before = damage(bystander);
        fire(lrm, target, ALWAYS_MISSES, toHit + 1);
        assertEquals(before, damage(bystander));

        for (int i = 0; i < 20; i++) {
            lrm.getLinked().setShotsLeft(6);
            fire(lrm, target, ALWAYS_HITS, toHit);
        }
        assertEquals(before, damage(bystander), "+1 after a hit");
        set(OptionsConstants.ADVANCED_COMBAT_HOUSE_CLUSTER_SPILLOVER_MODIFIER, 0);
        for (int i = 0; i < 20; i++) {
            lrm.getLinked().setShotsLeft(6);
            fire(lrm, target, ALWAYS_HITS, toHit);
        }
        assertTrue(damage(bystander) > before);
    }

    // endregion

    // region Cascade

    @RepeatedTest(5)
    void missilesCascadeOverStackedSquads() throws Exception {
        BipedMek attacker = mek(0, ATTACKER_HEX);
        WeaponMounted lrm = weapon(attacker, "ISLRM20", "IS Ammo LRM-20");
        long mostSquadsHit = 0;
        for (int i = 0; i < 60; i++) {
            ConvInfantry target = squad(TARGET_HEX);
            List<ConvInfantry> others = List.of(squad(TARGET_HEX), squad(TARGET_HEX), squad(TARGET_HEX));
            lrm.getLinked().setShotsLeft(6);

            Vector<Report> reports = fire(lrm, target, ALWAYS_HITS, 12);

            assertEquals(8, casualties(target), "4 points, doubled in the open: the target is hit only once");
            long attacks = count(reports, REPORT_STRAY_SHOTS);
            long squadsHit = others.stream().filter(squad -> casualties(squad) > 0).count();
            assertTrue(attacks <= 3);
            assertEquals(attacks, squadsHit, "each attacked squad is hit with this roll");
            mostSquadsHit = Math.max(mostSquadsHit, squadsHit);
            target.setPosition(null);
            others.forEach(squad -> squad.setPosition(null));
        }
        assertTrue(mostSquadsHit > 1, "leftover missiles go on after a hit");
    }

    @RepeatedTest(5)
    void theOrderInTheHexIsRandom() throws Exception {
        WeaponMounted laser = weapon(mek(0, ATTACKER_HEX), "ISLargeLaser", null);
        BipedMek target = mek(1, TARGET_HEX);
        List<BipedMek> others = List.of(mek(1, TARGET_HEX), mek(1, TARGET_HEX), mek(1, TARGET_HEX));
        for (int i = 0; i < 90; i++) {
            fire(laser, target, ALWAYS_MISSES, 12);
        }
        // The single shot hits whichever unit comes first
        assertEquals(90 * 8, others.stream().mapToInt(StrayShotsTest::damage).sum());
        others.forEach(mek -> assertTrue(damage(mek) >= (10 * 8), "damage " + damage(mek)));
    }

    @Test
    void eachUnitIsAttackedOnceAtMostAndNeverTheTarget() throws Exception {
        BipedMek attacker = mek(0, ATTACKER_HEX);
        WeaponMounted lrm = weapon(attacker, "ISLRM20", "IS Ammo LRM-20");
        BipedMek target = mek(1, TARGET_HEX);
        List<BipedMek> others = List.of(mek(1, TARGET_HEX), mek(1, TARGET_HEX), mek(1, TARGET_HEX));

        // A roll of 2 misses all of them
        assertEquals(3, count(fire(lrm, target, ALWAYS_MISSES, 2), REPORT_STRAY_SHOTS));
        others.forEach(mek -> assertEquals(0, damage(mek)));

        for (int i = 0; i < 10; i++) {
            lrm.getLinked().setShotsLeft(6);
            int before = others.stream().mapToInt(StrayShotsTest::damage).sum();
            assertTrue(count(fire(lrm, target, ALWAYS_MISSES, 12), REPORT_STRAY_SHOTS) <= 3);
            int damage = others.stream().mapToInt(StrayShotsTest::damage).sum() - before;
            assertTrue((damage > 0) && (damage <= 20), "damage " + damage);
        }
        assertEquals(0, damage(target));
    }

    @Test
    void friendsAreSparedUnlessFriendlyFireIsOn() throws Exception {
        BipedMek attacker = mek(0, ATTACKER_HEX);
        WeaponMounted lrm = weapon(attacker, "ISLRM20", "IS Ammo LRM-20");
        BipedMek target = mek(1, TARGET_HEX);
        mek(0, TARGET_HEX);
        assertEquals(0, count(fire(lrm, target, ALWAYS_MISSES, 12), REPORT_STRAY_SHOTS));
        set(OptionsConstants.BASE_FRIENDLY_FIRE, true);
        assertEquals(1, count(fire(lrm, target, ALWAYS_MISSES, 12), REPORT_STRAY_SHOTS));
    }

    // endregion

    // region All weapons

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
          // weapon, ammo, mode, shots, damage per shot
          "ISLRM20, IS Ammo LRM-20, -, 20, 1",
          "ISLRM20, IS Ammo LRM-20 Dead-Fire, -, 20, 2",
          "ISSRM6, IS Ammo SRM-6, -, 6, 2",
          "ISMRM40, IS MRM 40 Ammo, -, 40, 1",
          "CLATM12, Clan Ammo ATM-12, -, 12, 2",
          "ISMML9, IS Ammo MML-9 LRM, -, 9, 1",
          "ISRocketLauncher20, IS Ammo RL-20, -, 20, 1",
          "ISLBXAC10, IS LB 10-X Cluster Ammo, -, 10, 1",
          "CLHAG40, Clan HAG 40 Ammo, -, 40, 1",
          "ISSBGR, IS SBGauss Rifle Ammo, -, 15, 1",
          "ISUltraAC5, IS Ultra AC/5 Ammo, Ultra, 2, 5",
          "ISRotaryAC5, ISRotaryAC5 Ammo, 6-shot, 6, 5",
          "ISAC5, IS Ammo AC/5, Rapid, 2, 5",
          "ISGaussRifle, IS Gauss Ammo, -, 1, 15",
          "ISLargeLaser, -, -, 1, 8",
          "ISPPC, -, -, 1, 10",
          "ISMGA, IS Ammo MG - Full, -, 4, 2",
          "ISMekMortar8, IS Ammo SC Mortar-8, -, 8, 2",
          "ISMekMortar8, IS Ammo AP Mortar-8, -, 8, 1",
          "ISLRM20, IS Ammo LRM-20, Indirect, 20, 1",
          // Only indirect fire goes without the Streak lock, so that some missiles can miss
          "CLiATM12, Clan Ammo iATM-12, Indirect, 12, 2",
          "CLiATM12, Clan Ammo iATM-12 HE, Indirect, 12, 3",
          "CLiATM12, Clan Ammo iATM-12 ER, Indirect, 12, 1",
          "CLiATM12, Clan Ammo iATM-12 IMP, Indirect, 12, 1",
          // Squads of four troopers
          "ISBASmall Laser, -, -, 4, 3",
          "ISBASRM2, BA-SRM2 Ammo, -, 8, 2",
          "ISBALRM5, IS BA Ammo LRM-5, -, 20, 1",
          "CLBALBX, -, -, 16, 1"
    })
    void allWeaponsFollowTheSameRule(String weaponName, String ammoName, String mode, int shots, int damagePerShot)
          throws Exception {
        WeaponMounted weapon = readyWeapon(weaponName, ammoName, mode);
        Entity attacker = weapon.getEntity();
        BipedMek target = mek(1, TARGET_HEX);

        // Without another unit
        fire(weapon, target, ALWAYS_MISSES, 12);
        int heat = attacker.heatBuildup;
        int shotsUsed = (ammoName == null) ? 0 : (20 - weapon.getLinked().getBaseShotsLeft());

        BipedMek first = mek(1, TARGET_HEX);
        BipedMek second = mek(1, TARGET_HEX);
        int highestDamage = 0;
        for (int i = 0; i < 30; i++) {
            attacker.heatBuildup = 0;
            weapon.setJammed(false);
            weapon.setFired(false);
            if (ammoName != null) {
                weapon.getLinked().setShotsLeft(20);
            }
            int before = damage(first) + damage(second);
            Vector<Report> reports = fire(weapon, target, ALWAYS_MISSES, 12);
            int damage = damage(first) + damage(second) - before;

            assertTrue(damage > 0, "hits another unit");
            assertTrue(damage <= (shots * damagePerShot), "no more hits than shots: " + damage);
            assertEquals(0, damage % damagePerShot);
            assertTrue(count(reports, REPORT_STRAY_SHOTS) <= Math.min(2, shots));
            assertEquals(heat, attacker.heatBuildup, "no extra heat");
            if (ammoName != null) {
                assertEquals(20 - shotsUsed, weapon.getLinked().getBaseShotsLeft(), "no extra ammo");
            }
            highestDamage = Math.max(highestDamage, damage);
        }
        assertEquals(0, damage(target));
        assertTrue((shots == 1) || (highestDamage > damagePerShot), "more than one shot can hit");

        // Leftover shots after a hit
        int damageBefore = damage(first) + damage(second);
        for (int i = 0; i < 60; i++) {
            weapon.setJammed(false);
            weapon.setFired(false);
            if (ammoName != null) {
                weapon.getLinked().setShotsLeft(20);
            }
            int before = damage(target) + damage(first) + damage(second);
            Vector<Report> reports = fire(weapon, target, ALWAYS_HITS, 12);
            int damage = damage(target) + damage(first) + damage(second) - before;
            assertTrue(damage <= (shots * damagePerShot), "no more hits than shots: " + damage);
            assertEquals(shots, shotsOnTarget(reports, shots) + firstNumber(reports, REPORT_STRAY_SHOTS),
                  "each shot hits the target or flies on");
        }
        assertEquals(shots > 1, (damage(first) + damage(second)) > damageBefore);
    }

    @ParameterizedTest
    @CsvSource({ "ISStreakSRM6, IS Streak SRM 6 Ammo", "CLiATM12, Clan Ammo iATM-12" })
    void aStreakLauncherWithoutLockFiresNothing(String weaponName, String ammoName) throws Exception {
        WeaponMounted streak = weapon(mek(0, ATTACKER_HEX), weaponName, ammoName);
        BipedMek target = mek(1, TARGET_HEX);
        mek(1, TARGET_HEX);
        assertEquals(0, count(fire(streak, target, ALWAYS_MISSES, 12), REPORT_STRAY_SHOTS));
    }

    // endregion

    // region Infantry targets

    /** These hit conventional infantry with everything they fire, so nothing is left after a hit. */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
          "ISMGA, IS Ammo MG - Full, -, 4",
          "ISSRM6, IS Ammo SRM-6 Inferno, -, 6",
          "CLiATM12, Clan Ammo iATM-12 IIW, Indirect, 12"
    })
    void weaponsThatHitInfantryWithEverythingLeaveNothing(String weaponName, String ammoName, String mode, int shots)
          throws Exception {
        WeaponMounted weapon = readyWeapon(weaponName, ammoName, mode);
        for (int i = 0; i < 30; i++) {
            ConvInfantry target = squad(TARGET_HEX);
            ConvInfantry other = squad(TARGET_HEX);
            weapon.getLinked().setShotsLeft(20);
            assertEquals(0, count(fire(weapon, target, ALWAYS_HITS, 12), REPORT_STRAY_SHOTS));
            assertTrue(casualties(target) > 0);
            assertEquals(0, casualties(other));

            // After a miss, everything reaches the next squad and nothing goes on from there
            target.setPosition(null);
            ConvInfantry missed = squad(TARGET_HEX);
            ConvInfantry last = squad(TARGET_HEX);
            weapon.getLinked().setShotsLeft(20);
            Vector<Report> reports = fire(weapon, missed, ALWAYS_MISSES, 12);
            assertEquals(1, count(reports, REPORT_STRAY_SHOTS));
            assertEquals(shots, firstNumber(reports, REPORT_STRAY_SHOTS));
            assertEquals(0, casualties(missed));
            assertTrue((casualties(other) > 0) != (casualties(last) > 0));
            List.of(other, missed, last).forEach(squad -> squad.setPosition(null));
        }
    }

    /** Leftovers of the other weapons go on to more squads, and the target is not hit again. */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
          "ISMekMortar8, IS Ammo SC Mortar-8, -",
          "ISMekMortar8, IS Ammo AP Mortar-8, -",
          "CLiATM12, Clan Ammo iATM-12, Indirect",
          "ISBASmall Laser, -, -",
          "ISBASRM2, BA-SRM2 Ammo, -",
          "CLBALBX, -, -"
    })
    void leftoversReachOtherSquads(String weaponName, String ammoName, String mode) throws Exception {
        WeaponMounted weapon = readyWeapon(weaponName, ammoName, mode);
        int otherSquadsHit = 0;
        for (int i = 0; i < 60; i++) {
            ConvInfantry target = squad(TARGET_HEX);
            List<ConvInfantry> others = List.of(squad(TARGET_HEX), squad(TARGET_HEX));
            if (ammoName != null) {
                weapon.getLinked().setShotsLeft(20);
            }
            Vector<Report> reports = fire(weapon, target, ALWAYS_HITS, 12);
            assertTrue(casualties(target) > 0);
            long squadsHit = others.stream().filter(squad -> casualties(squad) > 0).count();
            assertEquals(count(reports, REPORT_STRAY_SHOTS), squadsHit);
            otherSquadsHit += (int) squadsHit;
            target.setPosition(null);
            others.forEach(squad -> squad.setPosition(null));
        }
        assertTrue(otherSquadsHit > 0);
    }

    // endregion

    // region Swarm missiles

    private static List<Integer> swarmMissilesFlyingOn(Vector<Report> reports) {
        return reports.stream()
              .filter(report -> report.messageId == 3420)
              .map(report -> firstNumber(new Vector<>(List.of(report)), 3420))
              .toList();
    }

    private ConvInfantry squadOf(int troopers) {
        ConvInfantry squad = squad(TARGET_HEX);
        squad.setSquadCount(1);
        squad.setSquadSize(troopers);
        squad.autoSetInternal();
        return squad;
    }

    private static boolean isKilled(ConvInfantry squad) {
        return squad.isDestroyed() || squad.isDoomed();
    }

    /** The 20 missiles do 4 points of damage, doubled in the open. */
    @ParameterizedTest
    @CsvSource({ "IS Ammo LRM-20 Swarm", "IS Ammo LRM-20 Swarm-I" })
    void swarmMissilesUseOnlyWhatKillsTheInfantry(String ammoName) throws Exception {
        WeaponMounted weapon = readyWeapon("ISLRM20", ammoName, null);
        weapon.getEntity().getCrew().setGunnery(0, 0);
        int othersKilled = 0;
        for (int i = 0; i < 30; i++) {
            ConvInfantry target = squadOf(2);
            List<ConvInfantry> others = List.of(squadOf(2), squadOf(2), squadOf(2));
            weapon.getLinked().setShotsLeft(20);
            Vector<Report> reports = fire(weapon, target, ALWAYS_HITS, 12);

            assertTrue(isKilled(target));
            List<Integer> flyingOn = swarmMissilesFlyingOn(reports);
            assertEquals(15, flyingOn.getFirst(), "2 of 8 points were needed, so a quarter of the missiles");
            for (int attack = 1; attack < flyingOn.size(); attack++) {
                assertTrue(flyingOn.get(attack) <= flyingOn.get(attack - 1), flyingOn.toString());
            }
            assertEquals(0, count(reports, REPORT_STRAY_SHOTS));
            othersKilled += (int) others.stream().filter(StrayShotsTest::isKilled).count();
            assertEquals(19, weapon.getLinked().getBaseShotsLeft(), "one salvo of ammo");
            target.setPosition(null);
            others.forEach(squad -> squad.setPosition(null));
        }
        assertTrue(othersKilled > 30, "killed " + othersKilled);
    }

    @Test
    void swarmMissilesStopAtInfantryThatSurvivesOrWithoutTheRule() throws Exception {
        WeaponMounted weapon = readyWeapon("ISLRM20", "IS Ammo LRM-20 Swarm", null);
        ConvInfantry platoon = squadOf(28);
        ConvInfantry other = squadOf(2);
        assertEquals(List.of(), swarmMissilesFlyingOn(fire(weapon, platoon, ALWAYS_HITS, 12)));
        assertEquals(20, platoon.getInternal(ConvInfantry.LOC_INFANTRY));
        platoon.setPosition(null);

        // The whole burst of the infantry spillover rule must not be added to the missiles
        set(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER, true);
        set(OptionsConstants.ADVANCED_COMBAT_HOUSE_CLUSTER_HEX_SPILLOVER, false);
        ConvInfantry target = squadOf(2);
        Vector<Report> reports = fire(weapon, target, ALWAYS_HITS, 12);
        assertTrue(isKilled(target));
        assertEquals(List.of(), swarmMissilesFlyingOn(reports));
        assertEquals(2, other.getInternal(ConvInfantry.LOC_INFANTRY));
    }

    // endregion

    // region Line of fire

    @Test
    void onlyMissesReachUnitsInFrontAndBothReachUnitsBehind() throws Exception {
        WeaponMounted laser = weapon(mek(0, ATTACKER_HEX), "ISLargeLaser", null);
        BipedMek target = mek(1, TARGET_HEX);
        BipedMek elsewhere = mek(1, OTHER_HEX);
        BipedMek behind = mek(1, HEX_BEHIND);
        fire(laser, target, ALWAYS_MISSES, 12);
        assertEquals(8, damage(behind));
        BipedMek inFront = mek(1, HEX_IN_FRONT);
        fire(laser, target, ALWAYS_MISSES, 12);
        assertEquals(8, damage(inFront), "the unit in front comes first");
        assertEquals(8, damage(behind));

        WeaponMounted lbx = weapon(mek(0, ATTACKER_HEX), "ISLBXAC10", "IS LB 10-X Cluster Ammo");
        for (int i = 0; i < 20; i++) {
            lbx.getLinked().setShotsLeft(20);
            fire(lbx, target, ALWAYS_HITS, 12);
        }
        assertEquals(8, damage(inFront), "pellets of a hit do not fly back");
        assertTrue(damage(behind) > 8);
        assertEquals(0, damage(elsewhere));
    }

    @Test
    void shotsThatHitNoUnitDamageABuildingOrWoods() throws Exception {
        WeaponMounted laser = weapon(mek(0, new Coords(8, 12)), "ISLargeLaser", null);
        BipedMek target = mek(1, HEX_BEFORE_BUILDING);
        int factor = game.getBoard().getBuildingAt(BUILDING_HEX).getCurrentCF(BUILDING_HEX);
        assertEquals(1, count(fire(laser, target, ALWAYS_MISSES, 12), REPORT_BUILDING));
        assertEquals(factor - 8, game.getBoard().getBuildingAt(BUILDING_HEX).getCurrentCF(BUILDING_HEX));
        assertEquals(0, count(fire(laser, target, ALWAYS_HITS, 12), REPORT_BUILDING));

        WeaponMounted other = weapon(mek(0, new Coords(0, 12)), "ISLargeLaser", null);
        BipedMek inWoods = mek(1, WOODS_HEX);
        int terrainFactor = game.getBoard().getHex(WOODS_HEX).getTerrain(Terrains.WOODS).getTerrainFactor();
        assertEquals(1, count(fire(other, inWoods, ALWAYS_MISSES, 12), REPORT_VEGETATION));
        assertEquals(terrainFactor - 8,
              game.getBoard().getHex(WOODS_HEX).getTerrain(Terrains.WOODS).getTerrainFactor());

        set(OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAY_SHOTS, false);
        assertEquals(0, count(fire(laser, target, ALWAYS_MISSES, 12), REPORT_BUILDING));
    }

    // endregion
}
