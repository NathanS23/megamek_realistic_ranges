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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.Vector;

import megamek.client.ui.Messages;
import megamek.common.ECMInfo;
import megamek.common.GameBoardTestCase;
import megamek.common.Hex;
import megamek.common.HitData;
import megamek.common.Player;
import megamek.common.RangeType;
import megamek.common.Report;
import megamek.common.ToHitData;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.battleArmor.BattleArmor;
import megamek.common.board.Coords;
import megamek.common.enums.GamePhase;
import megamek.common.enums.MoveStepType;
import megamek.common.equipment.AmmoType;
import megamek.common.equipment.EquipmentType;
import megamek.common.equipment.EquipmentTypeLookup;
import megamek.common.equipment.WeaponMounted;
import megamek.common.equipment.WeaponType;
import megamek.common.game.Game;
import megamek.common.moves.MovePath;
import megamek.common.net.packets.Packet;
import megamek.common.options.OptionsConstants;
import megamek.common.rolls.TargetRoll;
import megamek.common.units.AeroSpaceFighter;
import megamek.common.units.BipedMek;
import megamek.common.units.ConvInfantry;
import megamek.common.units.Crew;
import megamek.common.units.CrewType;
import megamek.common.units.Dropship;
import megamek.common.units.Entity;
import megamek.common.units.EntityMovementMode;
import megamek.common.units.EntityMovementType;
import megamek.common.units.IBomber;
import megamek.common.units.Infantry;
import megamek.common.units.InfantryMount;
import megamek.common.units.Mek;
import megamek.common.units.ProtoMek;
import megamek.common.units.Tank;
import megamek.common.units.VTOL;
import megamek.common.weapons.Weapon;
import megamek.common.weapons.autoCannons.NailRivetGunWeapon;
import megamek.common.weapons.defensivePods.BPodWeapon;
import megamek.common.weapons.handlers.AttackHandler;
import megamek.common.weapons.handlers.FlamerHandler;
import megamek.common.weapons.handlers.MGHandler;
import megamek.common.weapons.handlers.WeaponHandler;
import megamek.common.weapons.handlers.srm.SRMHandler;
import megamek.common.weapons.infantry.InfantryWeapon;
import megamek.common.weapons.mgs.MGWeapon;
import megamek.common.weapons.mortars.MekMortarWeapon;
import megamek.common.weapons.ppc.clan.CLPlasmaCannon;
import megamek.common.weapons.ppc.innerSphere.ISHeavyPlasmaRifle;
import megamek.common.weapons.ppc.innerSphere.ISLightPlasmaRifle;
import megamek.common.weapons.ppc.innerSphere.ISPlasmaRifle;
import megamek.server.totalWarfare.TWDamageManager;
import megamek.server.totalWarfare.TWGameManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

/** Tests the combined arms house rules, each with its game option on and off. */
class CombinedArmsRulesTest extends GameBoardTestCase {

    private static final int REPORT_SPILLOVER = 6107;
    private static final Coords ATTACKER_HEX = new Coords(3, 9);
    private static final Coords TARGET_HEX = new Coords(3, 6);
    private static final Coords BUILDING_HEX = new Coords(6, 6);

    static {
        StringBuilder boardText = new StringBuilder("size 10 30\n");
        for (int y = 1; y <= 30; y++) {
            for (int x = 1; x <= 10; x++) {
                boolean isBuilding = (x == BUILDING_HEX.getX() + 1) && (y == BUILDING_HEX.getY() + 1);
                boardText.append(String.format("hex %02d%02d 0 \"%s\" \"\"%n", x, y,
                      isBuilding ? "building:2:0;bldg_elev:2;bldg_cf:40" : ""));
            }
        }
        initializeBoard("COMBINED_ARMS_BOARD", boardText.append("end").toString());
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
        game.setBoard(getBoard("COMBINED_ARMS_BOARD"));
        for (int id = 0; id < 2; id++) {
            Player player = new Player(id, "Player " + id);
            player.setTeam(id + 1);
            game.addPlayer(id, player);
        }
    }

    private void enable(String... optionNames) {
        for (String optionName : optionNames) {
            game.getOptions().getOption(optionName).setValue(true);
        }
    }

    private <T extends Entity> T deploy(T entity, int ownerId, Coords position) {
        entity.setGame(game);
        entity.setId(game.getNextEntityId());
        entity.setChassis(entity.getClass().getSimpleName());
        entity.setModel("" + entity.getId());
        entity.setCrew(new Crew((entity instanceof ConvInfantry) ? CrewType.INFANTRY_CREW : CrewType.SINGLE));
        entity.getCrew().setGunnery(0, 0);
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
            mek.initializeArmor(40, location);
            mek.initializeInternal(20, location);
            if (mek.hasRearArmor(location)) {
                mek.initializeRearArmor(40, location);
            }
        }
        return deploy(mek, ownerId, position);
    }

    private Tank tank(double weight, EntityMovementMode mode, int ownerId, Coords position) {
        Tank tank = new Tank();
        tank.setWeight(weight);
        tank.setMovementMode(mode);
        return deploy(tank, ownerId, position);
    }

    private ConvInfantry platoon(int ownerId, Coords position) {
        ConvInfantry platoon = new ConvInfantry();
        platoon.setMovementMode(EntityMovementMode.INF_LEG);
        platoon.setSquadSize(7);
        platoon.setSquadCount(1);
        platoon.autoSetInternal();
        return deploy(platoon, ownerId, position);
    }

    private static WeaponMounted addWeapon(Entity entity, String weaponName, String ammoName, int location)
          throws Exception {
        WeaponMounted weapon = (WeaponMounted) entity.addEquipment(EquipmentType.get(weaponName), location);
        if (ammoName != null) {
            weapon.setLinked(entity.addEquipment(EquipmentType.get(ammoName), location));
        }
        return weapon;
    }

    private static long countReports(Vector<Report> reports, int messageId) {
        return reports.stream().filter(report -> report.messageId == messageId).count();
    }

    // region Ranges

    @Test
    void rangeModifiersAreFlattened() {
        BipedMek mek = mek(0, ATTACKER_HEX);
        assertArrayEquals(new int[] { 0, 2, 4, 6 }, rangeModifiers(mek));

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);

        assertArrayEquals(new int[] { 0, 1, 2, 4 }, rangeModifiers(mek));
    }

    private static int[] rangeModifiers(Entity entity) {
        return new int[] { entity.getShortRangeModifier(), entity.getMediumRangeModifier(),
                           entity.getLongRangeModifier(), entity.getExtremeRangeModifier() };
    }

    private static void giveAbility(Entity entity, String ability, Object value) {
        entity.getCrew().getOptions().getOption(ability).setValue(value);
    }

    @Test
    void sniperOnlyLowersExtremeRangeWithFlatModifiers() {
        BipedMek mek = mek(0, ATTACKER_HEX);
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 5);
        giveAbility(mek, OptionsConstants.GUNNERY_SNIPER, true);
        giveAbility(fighter, OptionsConstants.GUNNERY_SNIPER, true);
        assertArrayEquals(new int[] { 0, 1, 2, 3 }, rangeModifiers(mek), "official rule");

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);

        assertArrayEquals(new int[] { 0, 1, 2, 2 }, rangeModifiers(mek));
        assertArrayEquals(new int[] { 0, 2, 4, 4 }, rangeModifiers(fighter), "airborne units keep +0/+2/+4/+6");
    }

    @Test
    void rangeMasterSwapsFlatModifiersButNotForExtremeRange() {
        BipedMek mek = mek(0, ATTACKER_HEX);
        giveAbility(mek, OptionsConstants.GUNNERY_RANGE_MASTER, Crew.RANGEMASTER_EXTREME);
        assertArrayEquals(new int[] { 6, 2, 4, 0 }, rangeModifiers(mek), "official rule");
        assertTrue(CombinedArmsRules.allowsExtremeRangeMaster(game.getOptions()));

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);

        assertFalse(CombinedArmsRules.allowsExtremeRangeMaster(game.getOptions()));
        assertArrayEquals(new int[] { 0, 1, 2, 4 }, rangeModifiers(mek), "no effect");
        giveAbility(mek, OptionsConstants.GUNNERY_RANGE_MASTER, Crew.RANGEMASTER_MEDIUM);
        assertArrayEquals(new int[] { 1, 0, 2, 4 }, rangeModifiers(mek));
        giveAbility(mek, OptionsConstants.GUNNERY_RANGE_MASTER, Crew.RANGEMASTER_LONG);
        assertArrayEquals(new int[] { 2, 1, 0, 4 }, rangeModifiers(mek));
        giveAbility(mek, OptionsConstants.GUNNERY_SNIPER, true);
        assertArrayEquals(new int[] { 2, 1, 0, 2 }, rangeModifiers(mek), "together with Sniper");
    }

    /** @return how much Sniper changes the to-hit number of a large laser (range 5/10/15/20) */
    private int sniperEffect(int distance, String targetTerrain, String terrainInFront) throws Exception {
        Coords targetHex = new Coords(3, 25 - distance);
        Coords hexInFront = new Coords(3, 26 - distance);
        game.getBoard().setHex(targetHex, new Hex(0, targetTerrain, ""));
        game.getBoard().setHex(hexInFront, new Hex(0, terrainInFront, ""));
        BipedMek attacker = mek(0, new Coords(3, 25));
        WeaponMounted laser = addWeapon(attacker, "ISLargeLaser", null, Mek.LOC_CENTER_TORSO);
        BipedMek target = mek(1, targetHex);
        WeaponAttackAction attack = new WeaponAttackAction(attacker.getId(), target.getId(),
              attacker.getEquipmentNum(laser));
        int standard = attack.toHit(game).getValue();
        assertTrue(standard < ToHitData.AUTOMATIC_FAIL, attack.toHit(game).getDesc());
        giveAbility(attacker, OptionsConstants.GUNNERY_SNIPER, true);
        int result = attack.toHit(game).getValue() - standard;
        game.removeEntity(attacker.getId(), 0);
        game.removeEntity(target.getId(), 0);
        // The tests share the board
        game.getBoard().setHex(targetHex, new Hex());
        game.getBoard().setHex(hexInFront, new Hex());
        return result;
    }

    @Test
    void sniperHelpsAgainstWoodsAndCoverAtLongAndExtremeRange() throws Exception {
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS, OptionsConstants.ADVANCED_COMBAT_TAC_OPS_RANGE);
        String lightWoods = "woods:1;foliage_elev:2";
        String heavyWoods = "woods:2;foliage_elev:2";
        String wall = "building:4:0;bldg_elev:1;bldg_cf:90";

        assertEquals(0, sniperEffect(5, lightWoods, ""), "short");
        assertEquals(0, sniperEffect(9, heavyWoods, ""), "medium");
        assertEquals(0, sniperEffect(13, "", ""), "long, in the open");
        assertEquals(-1, sniperEffect(13, lightWoods, ""), "long, light woods");
        assertEquals(-1, sniperEffect(13, heavyWoods, ""), "long, heavy woods");
        assertEquals(-1, sniperEffect(13, "", lightWoods), "long, behind woods");
        assertEquals(-1, sniperEffect(13, "", wall), "long, partial cover");
        assertEquals(-1, sniperEffect(13, lightWoods, wall), "only once");
        assertEquals(-2, sniperEffect(18, "", ""), "extreme, in the open");
        assertEquals(-3, sniperEffect(18, lightWoods, ""), "extreme, light woods");
    }

    @Test
    void weaponRangesAreDoubledExceptMinimumRange() throws Exception {
        WeaponMounted lrm = addWeapon(mek(0, ATTACKER_HEX), "ISLRM20", "IS Ammo LRM-20", Mek.LOC_CENTER_TORSO);
        assertArrayEquals(new int[] { 6, 7, 14, 21, 28 }, lrm.getType().getRanges(lrm));

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);

        assertArrayEquals(new int[] { 6, 14, 28, 42, 56 }, lrm.getType().getRanges(lrm));
    }

    @Test
    void toHitUsesTheDoubledAndFlattenedBracket() throws Exception {
        BipedMek attacker = mek(0, new Coords(3, 25));
        WeaponMounted laser = addWeapon(attacker, "ISMediumLaser", null, Mek.LOC_CENTER_TORSO);
        // 10 hexes: out of range normally, in medium range when doubled
        BipedMek target = mek(1, new Coords(3, 15));
        WeaponAttackAction attack = new WeaponAttackAction(attacker.getId(), target.getId(),
              attacker.getEquipmentNum(laser));
        assertTrue(attack.toHit(game).getValue() >= ToHitData.AUTOMATIC_FAIL, "out of range");

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        int standardToHit = attack.toHit(game).getValue();
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);

        assertTrue(standardToHit < ToHitData.AUTOMATIC_FAIL);
        assertEquals(standardToHit - 1, attack.toHit(game).getValue(), "medium range is +1 instead of +2");
    }

    @Test
    void aircraftMissileRangeIsDoubledOnceAndOnlyWhileAirborne() throws Exception {
        AeroSpaceFighter fighter = deploy(new AeroSpaceFighter(), 0, ATTACKER_HEX);
        WeaponMounted srm = addWeapon(fighter, "ISSRM6", "IS Ammo SRM-6", AeroSpaceFighter.LOC_NOSE);
        WeaponMounted laser = addWeapon(fighter, "ISMediumLaser", null, AeroSpaceFighter.LOC_NOSE);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_AIRCRAFT_MISSILE_RANGE);

        fighter.setAltitude(0);
        assertEquals(1, CombinedArmsRules.weaponRangeMultiplier(srm));
        fighter.setAltitude(5);
        assertEquals(2, CombinedArmsRules.weaponRangeMultiplier(srm));
        assertEquals(1, CombinedArmsRules.weaponRangeMultiplier(laser));

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        assertEquals(2, CombinedArmsRules.weaponRangeMultiplier(srm), "the two options do not stack");
        assertEquals(1.5, CombinedArmsRules.weaponRangeMultiplier(laser), "only missiles are doubled on aircraft");
        fighter.setAltitude(0);
        assertEquals(1.5, CombinedArmsRules.weaponRangeMultiplier(laser), "also after landing");

        VTOL vtol = deploy(new VTOL(), 0, ATTACKER_HEX);
        assertEquals(2, CombinedArmsRules.weaponRangeMultiplier(
              addWeapon(vtol, "ISMediumLaser", null, VTOL.LOC_FRONT)), "VTOLs are ground units");
    }

    @Test
    void generalOptionDoublesAircraftMissilesAndRaisesOtherAircraftRangesByHalf() throws Exception {
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 5);
        WeaponMounted lrm = addWeapon(fighter, "ISLRM20", "IS Ammo LRM-20", AeroSpaceFighter.LOC_NOSE);
        WeaponMounted autocannon = addWeapon(fighter, "ISAC10", "IS Ammo AC/10", AeroSpaceFighter.LOC_NOSE);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);

        assertEquals(12, lrm.getType().getATRanges(lrm)[1]);
        int[] ranges = autocannon.getType().getATRanges(autocannon);
        assertArrayEquals(new int[] { 9, 18, 30, 38 }, Arrays.copyOfRange(ranges, 1, 5));
        assertEquals(1.2, CombinedArmsRules.weaponBattleValueMultiplier(fighter, lrm.getType()), 1e-9);
        assertEquals(1.1, CombinedArmsRules.weaponBattleValueMultiplier(fighter, autocannon.getType()), 1e-9);
        WeaponMounted laser = addWeapon(fighter, "ISMediumLaser", null, AeroSpaceFighter.LOC_NOSE);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);
        assertEquals(1.05, CombinedArmsRules.weaponBattleValueMultiplier(fighter, laser.getType()), 1e-9);

        for (int range = 1; range <= 50; range++) {
            int baseRange = CombinedArmsRules.toBaseRange(laser, range);
            assertTrue(CombinedArmsRules.scaleRange(laser, baseRange) >= range, "range " + range);
            assertTrue(CombinedArmsRules.scaleRange(laser, baseRange - 1) < range, "range " + range);
        }
    }

    @Test
    void artilleryRangeAndValueDoNotChange() throws Exception {
        BipedMek mek = mek(0, ATTACKER_HEX);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        for (String artillery : List.of("ISLongTom", "ISSniper", "ISThumper", "ISArrowIV")) {
            WeaponMounted weapon = addWeapon(mek, artillery, null, Mek.LOC_CENTER_TORSO);
            assertEquals(1, CombinedArmsRules.weaponRangeMultiplier(weapon), artillery);
            assertEquals(1, CombinedArmsRules.weaponBattleValueMultiplier(mek, weapon.getType()), 1e-9, artillery);
        }
    }

    @Test
    void tagRangeIsDoubledOnGroundUnits() throws Exception {
        BipedMek spotter = mek(0, new Coords(3, 28));
        BipedMek target = mek(1, new Coords(3, 3));
        WeaponMounted tag = addWeapon(spotter, "ISTAG", null, Mek.LOC_CENTER_TORSO);
        WeaponMounted lightTag = addWeapon(spotter, "CLLightTAG", null, Mek.LOC_CENTER_TORSO);
        WeaponAttackAction attack = new WeaponAttackAction(spotter.getId(), target.getId(),
              spotter.getEquipmentNum(tag));
        game.setPhase(GamePhase.OFFBOARD);
        assertTrue(attack.toHit(game).getValue() >= ToHitData.AUTOMATIC_FAIL, "25 hexes is out of range");

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        assertArrayEquals(new int[] { 10, 18, 30, 36 }, Arrays.copyOfRange(tag.getType().getRanges(tag), 1, 5));
        assertArrayEquals(new int[] { 6, 12, 18, 24 },
              Arrays.copyOfRange(lightTag.getType().getRanges(lightTag), 1, 5));
        assertTrue(attack.toHit(game).getValue() < ToHitData.AUTOMATIC_FAIL, attack.toHit(game).getDesc());
    }

    @Test
    void tagRangeIsDoubledOnAircraftLikeMissiles() throws Exception {
        BipedMek target = mek(1, ATTACKER_HEX);
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 5);
        fighter.getPassedThrough().add(ATTACKER_HEX.translated(3));
        fighter.getPassedThrough().add(ATTACKER_HEX);
        WeaponMounted tag = addWeapon(fighter, "ISTAG", null, AeroSpaceFighter.LOC_NOSE);
        WeaponAttackAction attack = new WeaponAttackAction(fighter.getId(), target.getId(),
              fighter.getEquipmentNum(tag));
        game.setPhase(GamePhase.OFFBOARD);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_ALTITUDE_RANGE);
        assertTrue(attack.toHit(game).getValue() >= ToHitData.AUTOMATIC_FAIL, "20 hexes, TAG reaches 18 in a strike");

        // Either option doubles it, and they do not stack
        for (String option : List.of(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_AIRCRAFT_MISSILE_RANGE,
              OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE)) {
            enable(option);
            assertArrayEquals(new int[] { 10, 18, 30, 36 },
                  Arrays.copyOfRange(tag.getType().getRanges(tag), 1, 5));
            assertEquals(1, CombinedArmsRules.weaponBattleValueMultiplier(fighter, tag.getType()), 1e-9);
            assertTrue(attack.toHit(game).getValue() < ToHitData.AUTOMATIC_FAIL, attack.toHit(game).getDesc());
        }
    }

    @Test
    void tagValueDoesNotChange() throws Exception {
        BipedMek mek = mek(0, ATTACKER_HEX);
        WeaponMounted tag = addWeapon(mek, "ISTAG", null, Mek.LOC_CENTER_TORSO);
        int standardBV = mek.calculateBattleValue();
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE,
              OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);

        assertEquals(1, CombinedArmsRules.weaponBattleValueMultiplier(mek, tag.getType()), 1e-9);
        assertEquals(standardBV, mek.calculateBattleValue());
    }

    private AeroSpaceFighter fighter(int ownerId, Coords position, int altitude) {
        AeroSpaceFighter fighter = deploy(new AeroSpaceFighter(), ownerId, position);
        fighter.setAltitude(altitude);
        return fighter;
    }

    @Test
    void altitudeAddsFourHexesBetweenAirAndGround() throws Exception {
        BipedMek mek = mek(0, ATTACKER_HEX);
        AeroSpaceFighter fighter = fighter(1, ATTACKER_HEX.translated(0, 4), 3);
        WeaponMounted groundLaser = addWeapon(mek, "ISLargeLaser", null, Mek.LOC_CENTER_TORSO);
        WeaponMounted laser = addWeapon(fighter, "ISMediumLaser", null, AeroSpaceFighter.LOC_NOSE);
        WeaponMounted lrm = addWeapon(fighter, "ISLRM10", "IS Ammo LRM-10", AeroSpaceFighter.LOC_NOSE);

        assertEquals(10, Compute.effectiveWeaponDistance(game, mek, groundLaser, fighter), "option is off");
        assertEquals(0, Compute.effectiveWeaponDistance(game, fighter, laser, mek), "option is off");

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_ALTITUDE_RANGE);
        assertEquals(16, Compute.effectiveWeaponDistance(game, mek, groundLaser, fighter));
        assertEquals(16, Compute.effectiveWeaponDistance(game, fighter, laser, mek));
        assertEquals(16, Compute.effectiveWeaponDistance(game, fighter, lrm, mek));
        assertEquals(0, Compute.effectiveDistance(game, fighter, mek), "distances without a weapon do not change");

        fighter.getPassedThrough().add(ATTACKER_HEX);
        assertEquals(12, Compute.effectiveWeaponDistance(game, fighter, laser, mek), "nearest point of the path");
    }

    @Test
    void altitudeDifferenceCountsInAirToAirCombat() throws Exception {
        AeroSpaceFighter attacker = fighter(0, ATTACKER_HEX, 3);
        AeroSpaceFighter target = fighter(1, TARGET_HEX, 5);
        WeaponMounted laser = addWeapon(attacker, "ISMediumLaser", null, AeroSpaceFighter.LOC_NOSE);
        WeaponMounted lrm = addWeapon(attacker, "ISLRM10", "IS Ammo LRM-10", AeroSpaceFighter.LOC_NOSE);
        // Up to 16 hexes on a ground map count as 1 hex between aircraft
        assertEquals(1 + 2, Compute.effectiveWeaponDistance(game, attacker, laser, target));

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_ALTITUDE_RANGE);
        assertEquals(1 + 4, Compute.effectiveWeaponDistance(game, attacker, laser, target));
        assertEquals(1 + 4, Compute.effectiveWeaponDistance(game, attacker, lrm, target));
    }

    @Test
    void altitudeRangeSparesStrafingAndBombs() throws Exception {
        BipedMek mek = mek(1, ATTACKER_HEX);
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 3);
        WeaponMounted laser = addWeapon(fighter, "ISMediumLaser", null, AeroSpaceFighter.LOC_NOSE);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_ALTITUDE_RANGE);

        assertEquals(12, Compute.effectiveWeaponDistance(game, fighter, laser, mek, false));
        assertEquals(0, Compute.effectiveWeaponDistance(game, fighter, laser, mek, true), "strafing");
        for (String bombAttack : List.of(IBomber.DIVE_BOMB_ATTACK, IBomber.ALT_BOMB_ATTACK)) {
            WeaponMounted bomb = addWeapon(fighter, bombAttack, null, AeroSpaceFighter.LOC_NOSE);
            assertEquals(0, Compute.effectiveWeaponDistance(game, fighter, bomb, mek), bombAttack);
        }
    }

    @Test
    void onlyBeamAndRapidFireWeaponsAreStrafingWeapons() throws Exception {
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 3);
        for (String name : List.of("ISMediumLaser", "ISERLargeLaser", "ISMediumPulseLaser", "ISMediumXPulseLaser",
              "CLHeavyMediumLaser", "CLMediumChemLaser", "ISLightMG", "ISMG", "ISHeavyMG", "ISMGA", "ISFlamer",
              "ISHeavyFlamer", "ISERFlamer", "ISVehicleFlamer", "ISAC2", "ISAC5", "ISLAC2", "ISLAC5", "CLIMPAC5",
              "ISUltraAC2", "ISUltraAC20", "CLUltraAC10", "ISRotaryAC2", "ISRotaryAC5")) {
            assertTrue(CombinedArmsRules.isStrafingWeapon(addWeapon(fighter, name, null, AeroSpaceFighter.LOC_NOSE)),
                  name);
        }
        for (String name : List.of("ISAC10", "ISAC20", "ISLBXAC5", "ISLBXAC10", "ISLBXAC20", "ISGaussRifle", "ISPPC",
              "ISERPPC", "ISPlasmaRifle", "ISSRM6", "ISLRM20", "ISLaserAMS", "CLIMPAC10")) {
            assertFalse(CombinedArmsRules.isStrafingWeapon(addWeapon(fighter, name, null, AeroSpaceFighter.LOC_NOSE)),
                  name);
        }
    }

    private WeaponAttackAction strafe(Entity attacker, WeaponMounted weapon, Entity target, boolean isFirstShot) {
        WeaponAttackAction attack = new WeaponAttackAction(attacker.getId(), target.getId(),
              attacker.getEquipmentNum(weapon));
        attack.setStrafing(true);
        attack.setStrafingFirstShot(isFirstShot);
        return attack;
    }

    private boolean canStrafe(Entity attacker, WeaponMounted weapon, Entity target) {
        return strafe(attacker, weapon, target, true).toHit(game).getValue() != ToHitData.IMPOSSIBLE;
    }

    @Test
    void strafingOptionDecidesWhichWeaponsMayStrafe() throws Exception {
        BipedMek mek = mek(1, ATTACKER_HEX);
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 3);
        fighter.getPassedThrough().add(ATTACKER_HEX.translated(3));
        fighter.getPassedThrough().add(ATTACKER_HEX);
        WeaponMounted laser = addWeapon(fighter, "ISMediumLaser", null, AeroSpaceFighter.LOC_NOSE);
        WeaponMounted ppc = addWeapon(fighter, "ISPPC", null, AeroSpaceFighter.LOC_NOSE);
        WeaponMounted ac5 = addWeapon(fighter, "ISAC5", "IS Ammo AC/5", AeroSpaceFighter.LOC_NOSE);
        WeaponMounted ac10 = addWeapon(fighter, "ISAC10", "IS Ammo AC/10", AeroSpaceFighter.LOC_NOSE);
        assertTrue(canStrafe(fighter, laser, mek));
        assertTrue(canStrafe(fighter, ppc, mek), "standard rule");
        assertFalse(canStrafe(fighter, ac5, mek), "standard rule");

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAFE_BURST_WEAPONS_ONLY);
        assertTrue(canStrafe(fighter, laser, mek));
        assertFalse(canStrafe(fighter, ppc, mek));
        assertTrue(canStrafe(fighter, ac5, mek));
        assertFalse(canStrafe(fighter, ac10, mek));

        for (WeaponMounted weapon : List.of(ppc, ac10)) {
            WeaponAttackAction strike = new WeaponAttackAction(fighter.getId(), mek.getId(),
                  fighter.getEquipmentNum(weapon));
            assertTrue(strike.toHit(game).getValue() != ToHitData.IMPOSSIBLE, "may still strike one target");
        }
    }

    @Test
    void strafingOptionAppliesToVTOLs() throws Exception {
        BipedMek mek = mek(1, TARGET_HEX);
        VTOL vtol = deploy(new VTOL(), 0, TARGET_HEX.translated(3));
        vtol.setElevation(3);
        vtol.getStrafingCoords().add(TARGET_HEX);
        WeaponMounted machineGun = addWeapon(vtol, "ISMG", "IS Ammo MG - Full", VTOL.LOC_FRONT);
        WeaponMounted ppc = addWeapon(vtol, "ISPPC", null, VTOL.LOC_FRONT);
        assertTrue(canStrafe(vtol, ppc, mek), "standard rule");
        assertFalse(canStrafe(vtol, machineGun, mek), "standard rule");

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAFE_BURST_WEAPONS_ONLY);
        assertFalse(canStrafe(vtol, ppc, mek));
        for (WeaponMounted weapon : List.of(machineGun, addWeapon(vtol, "ISFlamer", null, VTOL.LOC_FRONT))) {
            assertTrue(canStrafe(vtol, weapon, mek), strafe(vtol, weapon, mek, true).toHit(game).getDesc());
        }
    }

    @Test
    void strafingAutocannonSpendsAmmoPerTargetAndHeatOnce() throws Exception {
        BipedMek firstTarget = mek(1, ATTACKER_HEX);
        BipedMek secondTarget = mek(1, ATTACKER_HEX.translated(3));
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 3);
        fighter.getPassedThrough().add(ATTACKER_HEX.translated(3));
        fighter.getPassedThrough().add(ATTACKER_HEX);
        WeaponMounted ac5 = addWeapon(fighter, "ISAC5", "IS Ammo AC/5", AeroSpaceFighter.LOC_NOSE);
        ac5.getLinked().setShotsLeft(2);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAFE_BURST_WEAPONS_ONLY);

        boolean isFirstShot = true;
        for (Entity target : List.of(firstTarget, secondTarget)) {
            WeaponAttackAction attack = strafe(fighter, ac5, target, isFirstShot);
            AttackHandler handler = ((Weapon) ac5.getType()).fire(attack, game, gameManager);
            assertNotNull(handler, attack.toHit(game).getDesc());
            handler.setStrafing(true);
            handler.setStrafingFirstShot(isFirstShot);
            handler.handle(GamePhase.FIRING, new Vector<>());
            isFirstShot = false;
        }

        assertEquals(0, ac5.getLinked().getBaseShotsLeft());
        assertEquals(1, fighter.heatBuildup);
        assertFalse(canStrafe(fighter, ac5, firstTarget), "out of ammo");
    }

    @Test
    void altitudeRangeReachesTheToHitNumberOfAStrikeAttack() throws Exception {
        BipedMek mek = mek(1, ATTACKER_HEX);
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 3);
        fighter.getPassedThrough().add(ATTACKER_HEX.translated(3));
        fighter.getPassedThrough().add(ATTACKER_HEX);
        WeaponMounted laser = addWeapon(fighter, "ISLargeLaser", null, AeroSpaceFighter.LOC_NOSE);
        WeaponAttackAction attack = new WeaponAttackAction(fighter.getId(), mek.getId(),
              fighter.getEquipmentNum(laser));
        int standardToHit = attack.toHit(game).getValue();
        assertTrue(standardToHit < ToHitData.AUTOMATIC_FAIL, attack.toHit(game).getDesc());

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_ALTITUDE_RANGE);
        assertEquals(standardToHit + 4, attack.toHit(game).getValue(), "12 hexes is long range (5/10/15)");
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        assertEquals(standardToHit + 2, attack.toHit(game).getValue(), "12 hexes is medium range (10/20/30)");
    }

    private int strikeModifier(AeroSpaceFighter fighter, WeaponMounted weapon, Entity target) {
        return Compute.getRangeMods(game, fighter, weapon, weapon.getLinkedAmmo(), target).getValue();
    }

    @Test
    void strikesUseTheGroundRangesOfTheWeapon() throws Exception {
        BipedMek mek = mek(1, ATTACKER_HEX);
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 3);
        WeaponMounted laser = addWeapon(fighter, "ISMediumLaser", null, AeroSpaceFighter.LOC_NOSE);
        WeaponMounted srm = addWeapon(fighter, "ISSRM6", "IS Ammo SRM-6", AeroSpaceFighter.LOC_NOSE);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_ALTITUDE_RANGE,
              OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);

        assertEquals(2, strikeModifier(fighter, laser, mek), "12 hexes of 6/12/18");
        assertEquals(2, strikeModifier(fighter, srm, mek), "12 hexes of 6/12/18");
        fighter.setAltitude(4);
        assertEquals(4, strikeModifier(fighter, laser, mek), "16 hexes of 6/12/18");
        fighter.setAltitude(7);
        assertEquals(TargetRoll.AUTOMATIC_FAIL, strikeModifier(fighter, laser, mek), "28 hexes");

        fighter.setAltitude(4);
        AeroSpaceFighter enemy = fighter(1, ATTACKER_HEX.translated(3, 8), 4);
        assertFalse(CombinedArmsRules.usesStrikeRanges(game, fighter, laser, enemy), "air-to-air keeps its brackets");
        assertEquals(9, laser.getType().getATRanges(laser)[RangeType.RANGE_SHORT]);
    }

    @Test
    void strikeDamageDoesNotDependOnAltitude() throws Exception {
        BipedMek mek = mek(1, ATTACKER_HEX);
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 4);
        fighter.getPassedThrough().add(ATTACKER_HEX);
        WeaponMounted srm = addWeapon(fighter, "ISSRM6", "IS Ammo SRM-6", AeroSpaceFighter.LOC_NOSE);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_ALTITUDE_RANGE,
              OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        int armor = mek.getTotalArmor();

        // SRMs have no Attack Value beyond Short range, and 16 hexes would be Medium in aerospace combat
        WeaponAttackAction attack = new WeaponAttackAction(fighter.getId(), mek.getId(),
              fighter.getEquipmentNum(srm));
        new SRMHandler(new ToHitData(2, "test"), attack, game, gameManager).handle(GamePhase.FIRING, new Vector<>());

        assertTrue(mek.getTotalArmor() < armor);
    }

    @Test
    void altitudeRangeGivesNoFalseC3Bonus() throws Exception {
        BipedMek mek = mek(0, ATTACKER_HEX);
        AeroSpaceFighter target = fighter(1, ATTACKER_HEX.translated(0, 4), 3);
        WeaponMounted laser = addWeapon(mek, "ISERLargeLaser", null, Mek.LOC_CENTER_TORSO);
        // 10 hexes is medium range, 16 is long range
        assertEquals(2, Compute.getRangeMods(game, mek, laser, null, target).getValue());

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_ALTITUDE_RANGE);
        assertEquals(4, Compute.getRangeMods(game, mek, laser, null, target).getValue());
    }

    @Test
    void airborneAttackersKeepTheStandardRangeModifiers() throws Exception {
        AeroSpaceFighter fighter = fighter(0, ATTACKER_HEX, 5);
        WeaponMounted laser = addWeapon(fighter, "ISLargeLaser", null, AeroSpaceFighter.LOC_NOSE);
        BipedMek mek = mek(0, ATTACKER_HEX);
        VTOL vtol = deploy(new VTOL(), 0, ATTACKER_HEX);
        vtol.setMovementMode(EntityMovementMode.VTOL);
        vtol.setElevation(3);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);

        assertArrayEquals(new int[] { 0, 2, 4, 6 }, rangeModifiers(fighter));
        assertArrayEquals(new int[] { 0, 1, 2, 4 }, rangeModifiers(mek));
        assertArrayEquals(new int[] { 0, 1, 2, 4 }, rangeModifiers(vtol), "VTOLs have elevation, not altitude");
        assertEquals(1, CombinedArmsRules.weaponBattleValueMultiplier(fighter, laser.getType()), 1e-9);
        assertEquals(1.15, CombinedArmsRules.weaponBattleValueMultiplier(mek, laser.getType()), 1e-9);
    }

    @Test
    void pointDefenseBayRangeIsDoubledInBothModes() throws Exception {
        Dropship dropship = deploy(new Dropship(), 0, ATTACKER_HEX);
        dropship.setAltitude(5);
        WeaponMounted bay = addWeapon(dropship, EquipmentTypeLookup.POINT_DEFENSE_BAY, null, Dropship.LOC_NOSE);
        bay.setMode("Point Defense");
        assertEquals(1, bay.getType().getRanges(bay)[1]);

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);

        assertEquals(2, bay.getType().getRanges(bay)[1]);
        bay.setMode("Normal");
        bay.newRound(1);
        assertEquals("Normal", bay.curMode().getName());
        assertEquals(12, bay.getType().getRanges(bay)[1]);
        assertEquals(12, bay.getType().getATRanges(bay)[1], "the range used for attacks");
        assertEquals(50, bay.getType().getATRanges(bay)[4]);
    }

    // endregion

    // region Stacking

    private boolean canEnter(Entity entering) {
        return Compute.stackingViolation(game, entering, TARGET_HEX, null, false, true) == null;
    }

    @Test
    void lightVehiclesCountHalfForStacking() {
        Tank entering = tank(20, EntityMovementMode.WHEELED, 0, ATTACKER_HEX);
        for (int i = 0; i < 3; i++) {
            tank(20, EntityMovementMode.HOVER, 0, TARGET_HEX);
        }
        assertFalse(canEnter(entering));

        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_LIGHT_VEHICLE_STACKING);

        assertTrue(canEnter(entering), "four light vehicles take the room of two units");
        tank(20, EntityMovementMode.HOVER, 0, TARGET_HEX);
        assertFalse(canEnter(entering), "a fifth light vehicle does not fit");
    }

    @Test
    void heavierUnitsStillCountInFull() {
        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_LIGHT_VEHICLE_STACKING);
        tank(26, EntityMovementMode.WHEELED, 0, TARGET_HEX);
        Tank entering = tank(25, EntityMovementMode.WHEELED, 0, ATTACKER_HEX);
        assertTrue(canEnter(entering));
        tank(25, EntityMovementMode.WHEELED, 0, TARGET_HEX);
        assertTrue(canEnter(entering), "1 + 0.5 + 0.5");
        assertFalse(canEnter(tank(60, EntityMovementMode.TRACKED, 0, ATTACKER_HEX)), "1 + 0.5 + 1");
    }

    @Test
    void infantryCountsAQuarterForStacking() {
        ConvInfantry entering = platoon(0, ATTACKER_HEX);
        platoon(0, TARGET_HEX);
        platoon(0, TARGET_HEX);
        assertFalse(canEnter(entering), "option is off");

        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_INFANTRY_STACKING);

        for (int i = 0; i < 5; i++) {
            platoon(0, TARGET_HEX);
        }
        assertTrue(canEnter(entering), "eight infantry units take the room of two units");
        platoon(0, TARGET_HEX);
        assertFalse(canEnter(entering), "a ninth infantry unit does not fit");
    }

    private ProtoMek protoMek(double weight, Coords position) {
        ProtoMek protoMek = new ProtoMek();
        protoMek.setWeight(weight);
        return deploy(protoMek, 0, position);
    }

    @Test
    void protoMeksCountLessForStacking() {
        ProtoMek entering = protoMek(9, ATTACKER_HEX);
        for (int i = 0; i < 4; i++) {
            protoMek(5, TARGET_HEX);
        }
        assertFalse(canEnter(entering), "option is off");

        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_PROTOMEK_STACKING);

        assertTrue(canEnter(entering), "a Point of five fits");
        protoMek(12, TARGET_HEX);
        assertTrue(canEnter(protoMek(10, ATTACKER_HEX)), "4 x 0.25 + 2 x 0.5");
        protoMek(12, TARGET_HEX);
        assertFalse(canEnter(entering), "4 x 0.25 + 2 x 0.5 leave no room");
    }

    @Test
    void infantryAndLightVehiclesShareTheRoom() {

        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_INFANTRY_STACKING,
              OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_LIGHT_VEHICLE_STACKING);
        for (int i = 0; i < 4; i++) {
            platoon(0, TARGET_HEX);
        }
        tank(20, EntityMovementMode.WHEELED, 0, TARGET_HEX);
        Tank entering = tank(20, EntityMovementMode.WHEELED, 0, ATTACKER_HEX);
        assertTrue(canEnter(entering), "4 x 0.25 + 2 x 0.5");
        tank(20, EntityMovementMode.WHEELED, 0, TARGET_HEX);
        assertFalse(canEnter(entering), "4 x 0.25 + 3 x 0.5");
    }

    // endregion

    // region Sensors

    @Test
    void ecmRangeGrowsByHalf() throws Exception {
        BipedMek mek = mek(0, ATTACKER_HEX);
        mek.addEquipment(EquipmentType.get("ISGuardianECMSuite"), Mek.LOC_CENTER_TORSO);
        assertEquals(6, mek.getECMRange());

        enable(OptionsConstants.ADVANCED_HOUSE_DOUBLE_SENSOR_RANGE);

        assertEquals(9, mek.getECMRange());
        ECMInfo ecmInfo = ComputeECM.computeAllEntitiesECMInfo(List.of(mek)).getFirst();
        assertEquals(9, ecmInfo.getRange(), "the radius shown on the board");
        assertEquals(3, CombinedArmsRules.ecmRange(mek, 2), "battle armor Angel ECM");
        assertEquals(0, CombinedArmsRules.ecmRange(mek, 0), "a single hex");
        assertEquals(8, CombinedArmsRules.sensorRange(mek, 4), "active probes stay doubled");
    }

    // endregion

    // region C3

    /** Creates a C3i network of the given units. */
    private static void linkByC3i(Entity... units) throws Exception {
        for (Entity unit : units) {
            unit.addEquipment(EquipmentType.get("ISC3iUnit"), Mek.LOC_LEFT_TORSO);
        }
        units[0].setC3NetIdSelf();
        for (int i = 1; i < units.length; i++) {
            units[i].setC3NetId(units[0]);
        }
    }

    @Test
    void c3NetworkAddsHalfTheBattleValue() throws Exception {
        BipedMek mek = mek(0, ATTACKER_HEX);
        BipedMek ally = mek(0, ATTACKER_HEX.translated(3));
        linkByC3i(mek, ally);
        assertEquals(100, mek.getExtraC3BV(1000));

        enable(OptionsConstants.ADVANCED_HOUSE_HALF_C3_BV);

        assertEquals(50, mek.getExtraC3BV(1000));
    }

    /** Declares an indirect LRM attack. */
    private WeaponAttackAction fireIndirectly(Entity attacker, Entity target) throws Exception {
        enable(OptionsConstants.BASE_INDIRECT_FIRE, OptionsConstants.ADVANCED_COMBAT_INDIRECT_ALWAYS_POSSIBLE);
        WeaponMounted lrm = addWeapon(attacker, "ISLRM10", "IS Ammo LRM-10", Mek.LOC_RIGHT_TORSO);
        ((Weapon) lrm.getType()).adaptToGameOptions(game.getOptions());
        lrm.setMode("Indirect");
        assertTrue(lrm.curMode().isIndirect());
        WeaponAttackAction attack = new WeaponAttackAction(attacker.getId(), target.getId(),
              attacker.getEquipmentNum(lrm));
        game.addAction(attack);
        return attack;
    }

    private static boolean hasModifier(ToHitData toHit, String messageKey) {
        return toHit.getDesc().contains(Messages.getString(messageKey));
    }

    @Test
    void c3NetworkSpotsForIndirectFireWithoutPenalties() throws Exception {
        String spotterAttacks = "WeaponAttackAction.SpotterAttacking";
        String attackerSpots = "WeaponAttackAction.AeSpotting";
        BipedMek target = mek(1, TARGET_HEX);
        BipedMek attacker = mek(0, ATTACKER_HEX.translated(3, 9));
        BipedMek spotter = mek(0, ATTACKER_HEX);
        linkByC3i(attacker, spotter);
        spotter.setSpotting(true);
        spotter.setSpotTarget(target.getTargetType(), target.getId());
        WeaponMounted laser = addWeapon(spotter, "ISMediumLaser", null, Mek.LOC_CENTER_TORSO);
        WeaponAttackAction spotterAttack = new WeaponAttackAction(spotter.getId(), target.getId(),
              spotter.getEquipmentNum(laser));
        game.addAction(spotterAttack);
        WeaponAttackAction indirectAttack = fireIndirectly(attacker, target);
        int standardToHit = indirectAttack.toHit(game).getValue();
        assertTrue(hasModifier(indirectAttack.toHit(game), spotterAttacks), indirectAttack.toHit(game).getDesc());
        assertTrue(hasModifier(spotterAttack.toHit(game), attackerSpots), spotterAttack.toHit(game).getDesc());

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_C3_SPOTTING);
        assertFalse(hasModifier(indirectAttack.toHit(game), spotterAttacks));
        assertFalse(hasModifier(spotterAttack.toHit(game), attackerSpots));
        assertEquals(standardToHit - 1, indirectAttack.toHit(game).getValue(), "the indirect fire modifier stays");

        // a unit outside the network that uses the same spotter
        BipedMek outsider = mek(0, ATTACKER_HEX.translated(3, 8));
        WeaponAttackAction outsiderAttack = fireIndirectly(outsider, target);
        assertTrue(hasModifier(outsiderAttack.toHit(game), spotterAttacks));
        assertTrue(hasModifier(spotterAttack.toHit(game), attackerSpots));
        assertFalse(hasModifier(indirectAttack.toHit(game), spotterAttacks), "the network keeps its advantage");
    }

    @Test
    void enemyECMBringsTheSpottingPenaltiesBack() throws Exception {
        BipedMek target = mek(1, TARGET_HEX);
        BipedMek attacker = mek(0, ATTACKER_HEX.translated(3, 9));
        BipedMek spotter = mek(0, ATTACKER_HEX);
        linkByC3i(attacker, spotter);
        spotter.setSpotting(true);
        spotter.setSpotTarget(target.getTargetType(), target.getId());
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_C3_SPOTTING);
        assertTrue(CombinedArmsRules.isC3Spotting(game, attacker, spotter));
        assertTrue(CombinedArmsRules.spotsForC3NetworkOnly(game, spotter));

        target.addEquipment(EquipmentType.get("ISGuardianECMSuite"), Mek.LOC_CENTER_TORSO);

        assertFalse(CombinedArmsRules.isC3Spotting(game, attacker, spotter));
        assertFalse(CombinedArmsRules.spotsForC3NetworkOnly(game, spotter));
    }

    // endregion

    // region VTOLs

    private VTOL vtol() {
        VTOL vtol = new VTOL();
        vtol.setWeight(20);
        vtol.setMovementMode(EntityMovementMode.VTOL);
        vtol.setOriginalWalkMP(8);
        for (int location = 0; location < vtol.locations(); location++) {
            vtol.initializeArmor(5, location);
            vtol.initializeInternal(2, location);
        }
        deploy(vtol, 0, new Coords(3, 28));
        vtol.setElevation(5);
        vtol.setFacing(0);
        return vtol;
    }

    private MovePath fly(VTOL vtol, int hexes, MoveStepType... finalSteps) {
        MovePath path = new MovePath(game, vtol);
        for (int i = 0; i < hexes; i++) {
            path.addStep(MoveStepType.FORWARDS);
        }
        for (MoveStepType step : finalSteps) {
            path.addStep(step);
        }
        return path;
    }

    @Test
    void vtolSprintsAtTwiceItsCruiseSpeedWithBothOptions() {
        VTOL vtol = vtol();
        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_SPRINT);
        assertFalse(fly(vtol, 16).isMoveLegal(), "needs the house rule");

        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_VTOL_SPRINT_EVADE);

        assertEquals(16, vtol.getSprintMP());
        MovePath path = fly(vtol, 16);
        assertTrue(path.isMoveLegal());
        assertEquals(EntityMovementType.MOVE_VTOL_SPRINT, path.getLastStepMovementType());
        assertFalse(fly(vtol, 17).isMoveLegal());
        assertEquals(EntityMovementType.MOVE_VTOL_RUN, fly(vtol, 12).getLastStepMovementType());

        game.getOptions().getOption(OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_SPRINT).setValue(false);
        assertFalse(fly(vtol, 16).isMoveLegal(), "needs TacOps Sprinting");
    }

    @Test
    void sprintingVtolChangesElevationByOneLevelAtMost() {
        VTOL vtol = vtol();
        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_SPRINT,
              OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_VTOL_SPRINT_EVADE);

        assertTrue(fly(vtol, 13, MoveStepType.UP).isMoveLegal());
        assertFalse(fly(vtol, 13, MoveStepType.UP, MoveStepType.UP).isMoveLegal());
        assertFalse(fly(vtol, 13, MoveStepType.UP, MoveStepType.DOWN).isMoveLegal());
        assertTrue(fly(vtol, 8, MoveStepType.UP, MoveStepType.UP).isMoveLegal(), "no limit without sprinting");

        MovePath climbFirst = new MovePath(game, vtol);
        climbFirst.addStep(MoveStepType.UP);
        climbFirst.addStep(MoveStepType.UP);
        for (int i = 0; i < 13; i++) {
            climbFirst.addStep(MoveStepType.FORWARDS);
        }
        assertFalse(climbFirst.isMoveLegal(), "climbing before the sprint counts too");
    }

    @Test
    void sprintingVtolMustMakeATurnModeCheckForSharpTurns() {
        VTOL vtol = vtol();
        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_SPRINT,
              OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_VTOL_SPRINT_EVADE);

        assertFalse(vtol.usesTurnMode(EntityMovementType.MOVE_VTOL_RUN));
        assertTrue(vtol.usesTurnMode(EntityMovementType.MOVE_VTOL_SPRINT));
        assertEquals(ToHitData.CHECK_FALSE,
              vtol.checkTurnModeFailure(EntityMovementType.MOVE_VTOL_SPRINT, 3, 15, TARGET_HEX).getValue());
        assertTrue(vtol.checkTurnModeFailure(EntityMovementType.MOVE_VTOL_SPRINT, 1, 15, TARGET_HEX).getValue()
              != ToHitData.CHECK_FALSE);
    }

    @Test
    void vtolCanEvadeInFlight() {
        VTOL vtol = vtol();
        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_EVADE,
              OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_VTOL_SPRINT_EVADE);

        MovePath path = fly(vtol, 5, MoveStepType.EVADE);

        assertTrue(path.isMoveLegal());
        assertEquals(EntityMovementType.MOVE_VTOL_RUN, path.getLastStepMovementType());
        assertTrue(path.getLastStep().isEvading());
        assertEquals(1, vtol.getEvasionBonus(), "the same as for Meks");
    }

    @Test
    void groundVehiclesCannotEvadeWhileVtolsCan() {
        Tank tank = tank(50, EntityMovementMode.TRACKED, 0, ATTACKER_HEX);
        tank.setOriginalWalkMP(4);
        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_EVADE,
              OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_SPRINT);
        MovePath standardPath = new MovePath(game, tank);
        standardPath.addStep(MoveStepType.EVADE);
        assertTrue(standardPath.isMoveLegal(), "standard MegaMek allows it");

        enable(OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_VTOL_SPRINT_EVADE);
        MovePath path = new MovePath(game, tank);
        path.addStep(MoveStepType.EVADE);
        assertFalse(path.isMoveLegal());
        assertEquals(tank.getRunMP(), tank.getSprintMP(), "no sprint either");
    }

    // endregion

    // region Infantry damage spillover

    private Vector<Report> fire(Entity attacker, WeaponMounted weapon, Entity target, int damage) throws Exception {
        WeaponAttackAction attack = new WeaponAttackAction(attacker.getId(), target.getId(),
              attacker.getEquipmentNum(weapon));
        ToHitData toHit = new ToHitData(2, "test");
        WeaponHandler handler = weapon.getType().getInternalName().contains("Flamer")
              ? new FlamerHandler(toHit, attack, game, gameManager) {
                  @Override
                  protected int calcDamagePerHit() {
                      return damage;
                  }
              }
              : new MGHandler(toHit, attack, game, gameManager) {
                  @Override
                  protected int calcDamagePerHit() {
                      nDamPerHit = damage;
                      return damage;
                  }
              };
        Vector<Report> reports = new Vector<>();
        handler.handle(GamePhase.FIRING, reports);
        return reports;
    }

    private static int troopers(ConvInfantry platoon) {
        return Math.max(0, platoon.getInternal(ConvInfantry.LOC_INFANTRY));
    }

    @Test
    void machineGunDamageSpillsOverUntilItIsUsedUp() throws Exception {
        BipedMek attacker = mek(0, ATTACKER_HEX);
        WeaponMounted machineGun = addWeapon(attacker, "ISMachine Gun", "IS Ammo MG - Full", Mek.LOC_LEFT_ARM);
        ConvInfantry first = platoon(1, TARGET_HEX);
        ConvInfantry second = platoon(1, TARGET_HEX);
        ConvInfantry third = platoon(1, TARGET_HEX);
        ConvInfantry elsewhere = platoon(1, TARGET_HEX.translated(0));
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER);

        // 8 points are 16 in the open: 7 kill the first squad, 7 the second and 2 troopers of the third
        Vector<Report> reports = fire(attacker, machineGun, first, 8);

        assertEquals(2, countReports(reports, REPORT_SPILLOVER));
        assertTrue(first.isDoomed());
        assertEquals(7 * 4 - 16, troopers(first) + troopers(second) + troopers(third) + 7,
              "open terrain doubles the damage only once");
        assertEquals(7, troopers(elsewhere));
    }

    @Test
    void flamerDamageSpillsOverOnlyWithTheOption() throws Exception {
        BipedMek attacker = mek(0, ATTACKER_HEX);
        WeaponMounted flamer = addWeapon(attacker, "ISFlamer", null, Mek.LOC_LEFT_ARM);
        ConvInfantry first = platoon(1, TARGET_HEX);
        ConvInfantry second = platoon(1, TARGET_HEX);

        assertEquals(0, countReports(fire(attacker, flamer, first, 5), REPORT_SPILLOVER));
        assertTrue(first.isDoomed());
        assertEquals(7, troopers(second));

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER);
        ConvInfantry third = platoon(1, TARGET_HEX.translated(3));
        ConvInfantry fourth = platoon(1, TARGET_HEX.translated(3));
        assertEquals(1, countReports(fire(attacker, flamer, third, 5), REPORT_SPILLOVER));
        assertTrue(troopers(fourth) < 7);
    }

    @Test
    void spilloverSparesFriendsUnlessItsFriendlyFireOptionIsOn() throws Exception {
        BipedMek attacker = mek(0, ATTACKER_HEX);
        WeaponMounted flamer = addWeapon(attacker, "ISFlamer", null, Mek.LOC_LEFT_ARM);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER, OptionsConstants.BASE_FRIENDLY_FIRE);
        ConvInfantry friend = platoon(0, TARGET_HEX);

        fire(attacker, flamer, platoon(1, TARGET_HEX), 5);
        assertEquals(7, troopers(friend));

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_SPILLOVER_FRIENDLY_FIRE);
        fire(attacker, flamer, platoon(1, TARGET_HEX), 5);
        assertTrue(troopers(friend) < 7);
    }

    private WeaponMounted spilloverMachineGun() throws Exception {
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER);
        return addWeapon(mek(0, ATTACKER_HEX), "ISMachine Gun", "IS Ammo MG - Full", Mek.LOC_LEFT_ARM);
    }

    @Test
    void armorOfTheFirstSquadDoesNotProtectTheNext() throws Exception {
        WeaponMounted machineGun = spilloverMachineGun();
        ConvInfantry armored = platoon(1, TARGET_HEX);
        armored.setCustomArmorDamageDivisor(2);
        assertEquals(2, armored.calcDamageDivisor());
        ConvInfantry unarmored = platoon(1, TARGET_HEX);

        // 10 points double to 20 in the open and halve to 10: 7 kill the squad, so 3 raw points are left
        fire(machineGun.getEntity(), machineGun, armored, 10);

        assertTrue(armored.isDoomed());
        assertEquals(1, troopers(unarmored), "3 raw points are 6 in the open, not 3");
    }

    @Test
    void nextSquadAppliesItsOwnArmor() throws Exception {
        WeaponMounted machineGun = spilloverMachineGun();
        ConvInfantry unarmored = platoon(1, TARGET_HEX);
        ConvInfantry armored = platoon(1, TARGET_HEX);
        armored.setCustomArmorDamageDivisor(2);

        // 7 of 14 points in the open kill the squad: 3.5 raw points are left
        fire(machineGun.getEntity(), machineGun, unarmored, 7);

        assertTrue(unarmored.isDoomed());
        assertEquals(7 - 4, troopers(armored), "3.5 raw points double to 7 and halve to 3.5");
    }

    @Test
    void buildingAbsorbsDamageForEachSquad() throws Exception {
        WeaponMounted machineGun = spilloverMachineGun();
        ConvInfantry first = platoon(1, BUILDING_HEX);
        ConvInfantry second = platoon(1, BUILDING_HEX);
        ConvInfantry upstairs = platoon(1, BUILDING_HEX);
        upstairs.setElevation(1);
        assertEquals(4, game.getBoard().getBuildingAt(BUILDING_HEX).getAbsorption(BUILDING_HEX));

        // The walls take 4 of 16 points and 7 kill the squad: 5 of 12, or 6.67 raw points, are left
        fire(machineGun.getEntity(), machineGun, first, 16);

        assertTrue(first.isDoomed());
        assertEquals(7 - 3, troopers(second), "the walls take another 4 points");
        assertEquals(7, troopers(upstairs), "another floor");
    }

    @Test
    void spilloverReachesOnlyEquallyDugInSquads() throws Exception {
        WeaponMounted machineGun = spilloverMachineGun();
        ConvInfantry inTrench = platoon(1, TARGET_HEX);
        inTrench.setDugIn(Infantry.DUG_IN_COMPLETE);

        assertEquals(0, countReports(fire(machineGun.getEntity(), machineGun, platoon(1, TARGET_HEX), 10),
              REPORT_SPILLOVER));
        assertEquals(7, troopers(inTrench));

        ConvInfantry otherInTrench = platoon(1, TARGET_HEX);
        otherInTrench.setDugIn(Infantry.DUG_IN_COMPLETE);
        fire(machineGun.getEntity(), machineGun, inTrench, 10);
        assertEquals(7 - 3, troopers(otherInTrench), "damage is not doubled in a trench");
    }

    private BattleArmor battleArmor(int ownerId, Coords position) {
        BattleArmor battleArmor = new BattleArmor();
        battleArmor.setSquadSize(4);
        battleArmor.refreshLocations();
        for (int trooper = 1; trooper <= 4; trooper++) {
            battleArmor.initializeArmor(2, trooper);
            battleArmor.initializeInternal(1, trooper);
        }
        return deploy(battleArmor, ownerId, position);
    }

    private static int pointsLeft(BattleArmor battleArmor) {
        int points = 0;
        for (int trooper = 1; trooper <= 4; trooper++) {
            points += Math.max(0, battleArmor.getArmor(trooper)) + Math.max(0, battleArmor.getInternal(trooper));
        }
        return points;
    }

    @Test
    void battleArmorAbsorbsTheBurstTrooperByTrooper() throws Exception {
        WeaponMounted machineGun = spilloverMachineGun();
        ConvInfantry squad = platoon(1, TARGET_HEX);
        BattleArmor battleArmor = battleArmor(1, TARGET_HEX);
        assertEquals(12, pointsLeft(battleArmor));

        // 20 in the open, 13 left over: 6.5 raw points
        Vector<Report> reports = fire(machineGun.getEntity(), machineGun, squad, 10);

        assertEquals(1, countReports(reports, REPORT_SPILLOVER));
        assertEquals(12 - 6, pointsLeft(battleArmor));
    }

    @Test
    void rawBurstIsTheRollBeforeMechanizedInfantryHalvesIt() throws Exception {
        WeaponMounted machineGun = spilloverMachineGun();
        ConvInfantry mechanized = platoon(1, TARGET_HEX);
        mechanized.setMovementMode(EntityMovementMode.HOVER);
        assertTrue(mechanized.isMechanized());
        ArgumentCaptor<HitData> hit = ArgumentCaptor.forClass(HitData.class);
        ArgumentCaptor<Integer> damage = ArgumentCaptor.forClass(Integer.class);

        for (int i = 0; i < 20; i++) {
            Mockito.clearInvocations(gameManager);
            ConvInfantry squad = platoon(1, TARGET_HEX.translated(3));
            squad.setMovementMode(EntityMovementMode.HOVER);
            WeaponAttackAction attack = new WeaponAttackAction(machineGun.getEntity().getId(), squad.getId(),
                  machineGun.getEntity().getEquipmentNum(machineGun));
            new MGHandler(new ToHitData(2, "test"), attack, game, gameManager).handle(GamePhase.FIRING, new Vector<>());
            Mockito.verify(gameManager, Mockito.atMost(1)).damageEntity(Mockito.eq(squad), hit.capture(),
                  damage.capture(), anyBoolean(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
                  anyBoolean());
            squad.setPosition(null);
        }

        assertFalse(hit.getAllValues().isEmpty());
        for (int i = 0; i < hit.getAllValues().size(); i++) {
            assertEquals(damage.getAllValues().get(i), (int) (hit.getAllValues().get(i).getRawBurst() / 2));
        }
    }

    private long spilloversFrom(WeaponType weaponType) throws Exception {
        return spilloversFrom(weaponType, AmmoType.Munitions.M_STANDARD);
    }

    private long spilloversFrom(WeaponType weaponType, AmmoType.Munitions munition) throws Exception {
        boolean isBattleArmorWeapon = weaponType.hasFlag(WeaponType.F_BA_WEAPON)
              && !weaponType.hasFlag(WeaponType.F_MEK_WEAPON) && !weaponType.hasFlag(WeaponType.F_TANK_WEAPON);
        Entity attacker = isBattleArmorWeapon ? battleArmor(0, ATTACKER_HEX) : mek(0, ATTACKER_HEX);
        attacker.applyDamage();
        int location = isBattleArmorWeapon ? BattleArmor.LOC_SQUAD : Mek.LOC_LEFT_ARM;
        WeaponMounted weapon = (WeaponMounted) attacker.addEquipment(weaponType, location);
        if (weaponType.hasFlag(WeaponType.F_MGA)) {
            EquipmentType machineGun = EquipmentType.allTypes().stream()
                  .filter(type -> (type instanceof MGWeapon mg) && (mg.getRackSize() == weaponType.getRackSize()))
                  .findFirst().orElseThrow();
            weapon.addWeaponToBay((WeaponMounted) attacker.addEquipment(machineGun, location));
        }
        if ((weaponType.getAmmoType() != AmmoType.AmmoTypeEnum.NA) && !(weaponType instanceof InfantryWeapon)) {
            AmmoType ammoType = AmmoType.getMunitionsFor(weaponType.getAmmoType()).stream()
                  .filter(ammo -> ammo.getMunitionType().contains(munition))
                  .filter(ammo -> ammo.getRackSize() == weaponType.getRackSize())
                  .findFirst().orElseThrow();
            weapon.setLinked(attacker.addEquipment(ammoType, location));
        }
        // Even the weakest roll does 2 points in the open, which kills a single trooper with damage to spare
        ConvInfantry first = trooper();
        ConvInfantry second = trooper();
        ToHitData toHit = new ToHitData(2, "test");
        WeaponAttackAction attack = new WeaponAttackAction(attacker.getId(), first.getId(),
              attacker.getEquipmentNum(weapon));
        Vector<Report> reports = new Vector<>();
        ((Weapon) weaponType).getCorrectHandler(toHit, attack, game, gameManager).handle(GamePhase.FIRING, reports);
        assertTrue(first.isDoomed() || !rollsBurstDamage(weaponType), weaponType.getInternalName());
        for (Entity entity : List.of(attacker, first, second)) {
            entity.setPosition(null);
        }
        return countReports(reports, REPORT_SPILLOVER);
    }

    private ConvInfantry trooper() {
        ConvInfantry trooper = platoon(1, TARGET_HEX);
        trooper.setSquadSize(1);
        trooper.autoSetInternal();
        return trooper;
    }

    private static boolean rollsBurstDamage(WeaponType weaponType) {
        return (weaponType.getInfantryDamageClass() >= WeaponType.WEAPON_BURST_HALF_D6)
              && (weaponType.getInfantryDamageClass() <= WeaponType.WEAPON_BURST_7D6);
    }

    @Test
    void damageOfEveryBurstFireWeaponSpillsOver() throws Exception {
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER);
        List<String> withoutSpillover = new ArrayList<>();
        Set<String> burstWeapons = new TreeSet<>();
        for (EquipmentType equipmentType : EquipmentType.allTypes()) {
            if ((equipmentType instanceof WeaponType weaponType) && rollsBurstDamage(weaponType)) {
                burstWeapons.add(weaponType.getInternalName());
                if (spilloversFrom(weaponType) == 0) {
                    withoutSpillover.add(weaponType.getInternalName());
                }
            }
        }

        assertEquals(List.of(), withoutSpillover);
        assertTrue(burstWeapons.containsAll(Set.of("Flamer", "Machine Gun", "ISSmallPulseLaser", "CLAPGaussRifle")),
              burstWeapons.toString());
    }

    @Test
    void damageOfWeaponsWithTheirOwnInfantryDiceSpillsOver() throws Exception {
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER);
        List<String> withoutSpillover = new ArrayList<>();
        int testedWeapons = 0;
        for (EquipmentType equipmentType : EquipmentType.allTypes()) {
            if (!(equipmentType instanceof WeaponType weaponType)) {
                continue;
            }
            boolean isMortar = weaponType instanceof MekMortarWeapon;
            boolean rollsOwnDice = isMortar || (weaponType instanceof ISPlasmaRifle)
                  || (weaponType instanceof ISLightPlasmaRifle) || (weaponType instanceof ISHeavyPlasmaRifle)
                  || (weaponType instanceof CLPlasmaCannon) || (weaponType instanceof NailRivetGunWeapon)
                  || (weaponType instanceof BPodWeapon)
                  || ((weaponType instanceof InfantryWeapon) && weaponType.hasFlag(WeaponType.F_INF_BURST));
            if (rollsOwnDice) {
                testedWeapons++;
                AmmoType.Munitions munition = isMortar ? AmmoType.Munitions.M_ANTI_PERSONNEL
                      : AmmoType.Munitions.M_STANDARD;
                if (spilloversFrom(weaponType, munition) == 0) {
                    withoutSpillover.add(weaponType.getInternalName());
                }
            }
        }

        assertEquals(List.of(), withoutSpillover);
        assertTrue(testedWeapons > 30, "tested " + testedWeapons);
    }

    private long spilloversFromPlatoon(String weaponName, InfantryMount mount, int distance) throws Exception {
        ConvInfantry attacker = platoon(0, TARGET_HEX.translated(3, distance));
        attacker.setSquadSize(28);
        attacker.autoSetInternal();
        attacker.applyDamage();
        attacker.setMount(mount);
        attacker.setPrimaryWeapon((InfantryWeapon) EquipmentType.get(weaponName));
        WeaponMounted weapon = addWeapon(attacker, weaponName, null, ConvInfantry.LOC_INFANTRY);
        ConvInfantry first = trooper();
        ConvInfantry second = trooper();
        WeaponAttackAction attack = new WeaponAttackAction(attacker.getId(), first.getId(),
              attacker.getEquipmentNum(weapon));
        Vector<Report> reports = new Vector<>();
        ((Weapon) weapon.getType()).getCorrectHandler(new ToHitData(2, "test"), attack, game, gameManager)
              .handle(GamePhase.FIRING, reports);
        assertTrue(first.isDoomed());
        for (Entity entity : List.of(attacker, first, second)) {
            entity.setPosition(null);
        }
        return countReports(reports, REPORT_SPILLOVER);
    }

    @Test
    void platoonsSpillOverOnlyWithBurstDice() throws Exception {
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER);
        String rifle = EquipmentTypeLookup.INFANTRY_ASSAULT_RIFLE;

        assertEquals(0, spilloversFromPlatoon(rifle, null, 0), "rifles roll no dice");
        assertEquals(0, spilloversFromPlatoon(rifle, InfantryMount.TARIQ, 1), "mounts fight in the same hex only");
        InfantryMount fightingMount = InfantryMount.sampleMounts.stream()
              .filter(mount -> mount.getBurstDamageDice() > 0).findFirst().orElseThrow();
        assertEquals(1, spilloversFromPlatoon(rifle, fightingMount, 0));
    }

    @Test
    void painShuntOfTheTargetDoesNotReduceTheSpilledDamage() throws Exception {
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER);
        for (int i = 0; i < 20; i++) {
            BipedMek attacker = mek(0, ATTACKER_HEX);
            WeaponMounted plasma = addWeapon(attacker, "ISPlasmaRifle", "ISPlasmaRifleAmmo", Mek.LOC_LEFT_ARM);
            ConvInfantry shunted = trooper();
            shunted.getCrew().getOptions().getOption(OptionsConstants.MD_PAIN_SHUNT).setValue(true);
            ConvInfantry next = platoon(1, TARGET_HEX);
            next.setSquadSize(100);
            next.autoSetInternal();
            WeaponAttackAction attack = new WeaponAttackAction(attacker.getId(), shunted.getId(),
                  attacker.getEquipmentNum(plasma));
            ((Weapon) plasma.getType()).getCorrectHandler(new ToHitData(2, "test"), attack, game, gameManager)
                  .handle(GamePhase.FIRING, new Vector<>());

            // 12 to 22 points double in the open; the shunted trooper uses up 1 raw point
            int losses = 100 - troopers(next);
            assertTrue((losses >= 20) && (losses <= 44), "lost " + losses);
            shunted.setPosition(null);
            next.setPosition(null);
        }
    }

    @Test
    void damageOfOtherWeaponsDoesNotSpillOver() throws Exception {
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER);
        for (String name : List.of("ISMediumLaser", "ISMediumPulseLaser", "ISAC10", "ISGaussRifle")) {
            assertEquals(0, spilloversFrom((WeaponType) EquipmentType.get(name)), name);
        }
    }

    // endregion

    // region Battle Value

    private double offensiveMultiplier(String weaponName) throws Exception {
        BipedMek mek = mek(0, ATTACKER_HEX);
        WeaponMounted weapon = addWeapon(mek, weaponName, null, Mek.LOC_CENTER_TORSO);
        return CombinedArmsRules.weaponBattleValueMultiplier(mek, weapon.getType());
    }

    @Test
    void weaponMultipliersFollowTheBaseLongRange() throws Exception {
        assertEquals(1, offensiveMultiplier("ISLRM20"));
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS);
        assertEquals(1.05, offensiveMultiplier("ISMediumLaser"), 1e-9);
        assertEquals(1.15, offensiveMultiplier("ISLargeLaser"), 1e-9);
        assertEquals(1.25, offensiveMultiplier("ISLRM20"), 1e-9);

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        assertEquals(1.05 * 1.1, offensiveMultiplier("ISMediumLaser"), 1e-9);
        assertEquals(1.15 * 1.2, offensiveMultiplier("ISLargeLaser"), 1e-9);
        assertEquals(1.5, offensiveMultiplier("ISLRM20"), 1e-9);
    }

    @Test
    void unitBattleValueRisesWithTheRangeRulesOnly() throws Exception {
        Tank tank = tank(50, EntityMovementMode.TRACKED, 0, ATTACKER_HEX);
        tank.setOriginalWalkMP(4);
        int unarmedBV = tank.calculateBattleValue();
        addWeapon(tank, "ISLRM20", null, Tank.LOC_FRONT);
        int standardBV = tank.calculateBattleValue();

        enable(OptionsConstants.ADVANCED_HOUSE_DOUBLE_SENSOR_RANGE,
              OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAY_SHOTS,
              OptionsConstants.ADVANCED_COMBAT_HOUSE_INFANTRY_DAMAGE_SPILLOVER,
              OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_VTOL_SPRINT_EVADE,
              OptionsConstants.ADVANCED_GROUND_MOVEMENT_HOUSE_LIGHT_VEHICLE_STACKING);
        assertEquals(standardBV, tank.calculateBattleValue());

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS,
              OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        double weaponBV = standardBV - unarmedBV;
        assertTrue(weaponBV > 0);
        assertEquals(unarmedBV + (weaponBV * 1.5), tank.calculateBattleValue(), 1.5);
    }

    @Test
    void aircraftMissileOptionRaisesOnlyAircraftMissileValue() throws Exception {
        AeroSpaceFighter fighter = deploy(new AeroSpaceFighter(), 0, ATTACKER_HEX);
        WeaponMounted lrm = addWeapon(fighter, "ISLRM20", null, AeroSpaceFighter.LOC_NOSE);
        WeaponMounted laser = addWeapon(fighter, "ISLargeLaser", null, AeroSpaceFighter.LOC_NOSE);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_AIRCRAFT_MISSILE_RANGE);

        assertEquals(1.2, CombinedArmsRules.weaponBattleValueMultiplier(fighter, lrm.getType()), 1e-9);
        assertEquals(1, CombinedArmsRules.weaponBattleValueMultiplier(fighter, laser.getType()), 1e-9);
        assertEquals(1, offensiveMultiplier("ISLRM20"), 1e-9);
    }

    // endregion
}
