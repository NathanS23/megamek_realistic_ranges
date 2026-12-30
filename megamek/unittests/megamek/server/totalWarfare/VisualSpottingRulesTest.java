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
package megamek.server.totalWarfare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;

import java.util.Vector;

import megamek.common.GameBoardTestCase;
import megamek.common.LosEffects;
import megamek.common.Player;
import megamek.common.ToHitData;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.battleArmor.BattleArmor;
import megamek.common.board.Coords;
import megamek.common.compute.Compute;
import megamek.common.compute.VisualSpottingRules;
import megamek.common.compute.VisualSpottingRules.Identification;
import megamek.common.enums.GamePhase;
import megamek.common.equipment.EquipmentType;
import megamek.common.equipment.Sensor;
import megamek.common.equipment.WeaponMounted;
import megamek.common.game.Game;
import megamek.common.net.packets.Packet;
import megamek.common.options.OptionsConstants;
import megamek.common.planetaryConditions.Fog;
import megamek.common.planetaryConditions.Light;
import megamek.common.units.BipedMek;
import megamek.common.units.ConvInfantry;
import megamek.common.units.Crew;
import megamek.common.units.CrewType;
import megamek.common.units.Entity;
import megamek.common.units.EntityMovementMode;
import megamek.common.units.EntityMovementType;
import megamek.common.units.Mek;
import megamek.common.units.Tank;
import megamek.common.units.VTOL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** Tests the visual spotting house rule: spotting ranges, identification, signatures and sensor-lock fire. */
class VisualSpottingRulesTest extends GameBoardTestCase {

    private static final int ROUND = 3;

    static {
        initializeBoard("OPEN", board(-1, ""));
        initializeBoard("WOODS", board(3, "woods:1;foliage_elev:2"));
        initializeBoard("LIGHT_SMOKE", board(3, "woods:1;foliage_elev:2;smoke:1"));
        initializeBoard("HEAVY_SMOKE", board(3, "woods:1;foliage_elev:2;smoke:2"));
        initializeBoard("BUILDING", board(3, "building:2;bldg_elev:5;bldg_cf:40"));
    }

    /** @return a long narrow board with three rows of the given terrain that start at the given row */
    private static String board(int firstRow, String terrain) {
        StringBuilder boardText = new StringBuilder("size 6 110\n");
        for (int y = 1; y <= 110; y++) {
            for (int x = 1; x <= 6; x++) {
                boolean hasTerrain = (firstRow > 0) && (y >= firstRow) && (y < firstRow + 3);
                boardText.append(String.format("hex %02d%02d 0 \"%s\" \"\"%n", x, y, hasTerrain ? terrain : ""));
            }
        }
        return boardText.append("end").toString();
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
        Mockito.doNothing().when(gameManager).send(anyInt(), any(Packet.class));
        Mockito.doNothing().when(gameManager).entityUpdate(anyInt(), any(), anyBoolean(), any());
        game = gameManager.getGame();
        gameManager.setDamageManager(new TWDamageManager(gameManager, game));
        game.setBoard(getBoard("OPEN"));
        for (int id = 0; id < 2; id++) {
            Player player = new Player(id, "Player " + id);
            player.setTeam(id + 1);
            game.addPlayer(id, player);
        }
        game.setPhase(GamePhase.FIRING);
        game.setCurrentRound(ROUND);
        enable(OptionsConstants.ADVANCED_DOUBLE_BLIND, true);
        enable(OptionsConstants.ADVANCED_HOUSE_VISUAL_SPOTTING, true);
    }

    private void enable(String option, boolean value) {
        game.getOptions().getOption(option).setValue(value);
    }

    private <T extends Entity> T deploy(T entity, double weight, int ownerId, int row) {
        entity.setChassis("Unit");
        entity.setModel("");
        entity.setWeight(weight);
        entity.setGame(game);
        entity.setId(game.getNextEntityId());
        entity.setCrew(new Crew(CrewType.SINGLE));
        entity.getCrew().setGunnery(0, 0);
        entity.setOwner(game.getPlayer(ownerId));
        for (int location = 0; location < entity.locations(); location++) {
            entity.initializeArmor(20, location);
            entity.initializeInternal(10, location);
        }
        game.addEntity(entity);
        entity.setPosition(new Coords(2, row));
        entity.setDeployed(true);
        return entity;
    }

    private BipedMek mek(int ownerId, int row) {
        BipedMek mek = new BipedMek();
        mek.setOriginalWalkMP(4);
        // Units at the top of the board look down, the others look up
        deploy(mek, 50, ownerId, row);
        mek.setFacing((row == 0) ? 3 : 0);
        mek.setSecondaryFacing(mek.getFacing());
        return mek;
    }

    private Tank tank(double weight, int row) {
        Tank tank = new Tank();
        tank.setMovementMode(EntityMovementMode.TRACKED);
        return deploy(tank, weight, 1, row);
    }

    private ConvInfantry platoon(int ownerId, int row) {
        ConvInfantry platoon = new ConvInfantry();
        platoon.setSquadCount(4);
        platoon.setSquadSize(7);
        platoon.autoSetInternal();
        deploy(platoon, 3, ownerId, row);
        platoon.autoSetInternal();
        return platoon;
    }

    private static WeaponMounted addWeapon(Entity entity, String name) throws Exception {
        return (WeaponMounted) entity.addEquipment(EquipmentType.get(name), Mek.LOC_CENTER_TORSO);
    }

    private int range(Entity observer, Entity target) {
        return VisualSpottingRules.getEffectiveVisualSpotRange(game, observer, target);
    }

    private Identification identify(Entity observer, Entity target) {
        return VisualSpottingRules.identify(game, observer, target, null);
    }

    private void assertIdentifiedUpTo(int fullRange, int contactRange, Entity observer, Entity target) {
        assertIdentification(Identification.FULL, fullRange, observer, target);
        if (contactRange > fullRange) {
            assertIdentification(Identification.CONTACT, fullRange + 1, observer, target);
            assertIdentification(Identification.CONTACT, contactRange, observer, target);
        }
        assertIdentification(Identification.NONE, contactRange + 1, observer, target);
    }

    private void assertIdentification(Identification expected, int distance, Entity observer, Entity target) {
        target.setPosition(new Coords(2, distance));
        assertEquals(expected, identify(observer, target), "distance " + distance);
    }

    // region Spotting range

    @Test
    void sizeDecidesTheRange() {
        BipedMek observer = mek(0, 0);
        ConvInfantry infantryObserver = platoon(0, 0);
        VTOL vtol = new VTOL();
        vtol.setMovementMode(EntityMovementMode.VTOL);

        assertEquals(80, range(observer, mek(1, 5)));
        assertEquals(80, range(observer, tank(60, 5)));
        assertEquals(50, range(observer, tank(35, 5)));
        assertEquals(50, range(observer, deploy(vtol, 20, 1, 5)));
        assertEquals(50, range(observer, deploy(new BattleArmor(), 4, 1, 5)));
        assertEquals(10, range(observer, platoon(1, 5)));
        assertEquals(40, range(infantryObserver, mek(1, 5)), "infantry has no optics");
        assertEquals(5, range(infantryObserver, platoon(1, 5)));
    }

    @Test
    void movementAndHeatMakeTargetsEasierToSee() {
        BipedMek observer = mek(0, 0);
        BipedMek mek = mek(1, 5);
        ConvInfantry platoon = platoon(1, 5);

        mek.moved = EntityMovementType.MOVE_WALK;
        platoon.moved = EntityMovementType.MOVE_WALK;
        assertEquals(95, range(observer, mek));
        assertEquals(20, range(observer, platoon));
        mek.moved = EntityMovementType.MOVE_RUN;
        assertEquals(110, range(observer, mek));
        mek.moved = EntityMovementType.MOVE_JUMP;
        assertEquals(90, range(observer, mek));
        mek.moved = EntityMovementType.MOVE_NONE;
        mek.heat = 12;
        assertEquals(104, range(observer, mek));
    }

    @Test
    void weaponFireMakesTargetsEasierToSee() throws Exception {
        BipedMek observer = mek(0, 0);
        BipedMek mek = mek(1, 5);
        Tank lightTank = tank(20, 5);
        ConvInfantry platoon = platoon(1, 5);

        VisualSpottingRules.recordWeaponFire(game, lightTank, addWeapon(mek, "ISMediumLaser"));
        assertEquals(60, range(observer, lightTank));
        for (String heavyWeapon : new String[] { "ISPPC", "ISERPPC", "ISLRM10", "ISSRM2", "ISHeavyFlamer" }) {
            Tank shooter = tank(20, 5);
            VisualSpottingRules.recordWeaponFire(game, shooter, addWeapon(mek, heavyWeapon));
            assertEquals(85, range(observer, shooter), heavyWeapon);
        }
        VisualSpottingRules.recordWeaponFire(game, platoon,
              (WeaponMounted) platoon.addEquipment(EquipmentType.get("InfantryAssaultRifle"), 0));
        assertEquals(25, range(observer, platoon));
    }

    @Test
    void shutDownMeksAreColdAndSmall() {
        BipedMek observer = mek(0, 0);
        BipedMek mek = mek(1, 5);
        mek.heat = 20;
        mek.moved = EntityMovementType.MOVE_RUN;
        mek.markWeaponFired(ROUND, VisualSpottingRules.WeaponSignature.HEAVY, true);
        mek.setShutDown(true);

        assertEquals(50, range(observer, mek));
        assertEquals(0, VisualSpottingRules.seismicRange(game, mek));
    }

    @Test
    void darknessAndFogReduceTheRangeUnlessTheTargetIsHot() {
        BipedMek observer = mek(0, 0);
        BipedMek mek = mek(1, 5);

        game.getPlanetaryConditions().setLight(Light.DUSK);
        assertEquals(40, range(observer, mek));
        game.getPlanetaryConditions().setLight(Light.MOONLESS);
        assertEquals(20, range(observer, mek));
        game.getPlanetaryConditions().setLight(Light.DAY);
        game.getPlanetaryConditions().setFog(Fog.FOG_HEAVY);
        assertEquals(20, range(observer, mek));
        mek.heat = 10;
        assertEquals(75, range(observer, mek), "three quarters of 100");
    }

    @Test
    void signaturesLastUntilTheNextMovementPhaseIsOver() {
        BipedMek observer = mek(0, 0);
        Tank tank = tank(20, 5);
        tank.markWeaponFired(ROUND, VisualSpottingRules.WeaponSignature.HEAVY, false);
        tank.moved = EntityMovementType.MOVE_RUN;

        game.setPhase(GamePhase.END);
        assertEquals(85, range(observer, tank));

        game.setCurrentRound(ROUND + 1);
        tank.movedLastRound = tank.moved;
        tank.moved = EntityMovementType.MOVE_NONE;
        game.setPhase(GamePhase.MOVEMENT);
        assertEquals(85, range(observer, tank));
        assertEquals(40, VisualSpottingRules.seismicRange(game, tank));

        game.setPhase(GamePhase.FIRING);
        assertEquals(50, range(observer, tank));
        assertEquals(5, VisualSpottingRules.seismicRange(game, tank));
    }

    // endregion

    // region Identification

    @Test
    void halfTheRangeIdentifiesTheTarget() {
        assertIdentifiedUpTo(40, 80, mek(0, 0), mek(1, 5));
        assertIdentifiedUpTo(5, 10, mek(0, 0), platoon(1, 5));
    }

    @Test
    void probesAndTargetingComputersIdentifyFurtherAway() throws Exception {
        BipedMek probe = mek(0, 0);
        addMisc(probe, "BeagleActiveProbe");
        assertIdentifiedUpTo(80, 80, probe, mek(1, 5));

        BipedMek computer = mek(0, 0);
        addMisc(computer, "ISTargeting Computer");
        assertIdentifiedUpTo(60, 80, computer, mek(1, 5));
    }

    @Test
    void ecmBlocksTheProbe() throws Exception {
        BipedMek probe = mek(0, 0);
        addMisc(probe, "BeagleActiveProbe");
        BipedMek target = mek(1, 60);
        assertEquals(Identification.FULL, identify(probe, target));

        addMisc(target, "ISGuardianECMSuite");
        assertEquals(Identification.CONTACT, identify(probe, target));
        target.setPosition(new Coords(2, 40));
        assertEquals(Identification.FULL, identify(probe, target), "half the range is not affected");
    }

    @Test
    void tagAndNarcIdentifyTheTarget() {
        BipedMek observer = mek(0, 0);
        BipedMek tagged = mek(1, 100);
        assertEquals(Identification.NONE, identify(observer, tagged));
        tagged.setTaggedBy(mek(0, 90).getId());
        assertEquals(Identification.FULL, identify(observer, tagged));

        BipedMek narced = mek(1, 100);
        narced.attachNarcPod(new megamek.common.equipment.NarcPod(1, Mek.LOC_CENTER_TORSO));
        narced.newRound(ROUND + 1);
        assertEquals(Identification.FULL, identify(observer, narced));
    }

    @Test
    void c3NetworksShareWhatTheirMembersSee() throws Exception {
        BipedMek farAway = mek(0, 0);
        BipedMek close = mek(0, 70);
        BipedMek target = mek(1, 100);
        assertEquals(Identification.NONE, identify(farAway, target));

        for (BipedMek member : new BipedMek[] { farAway, close }) {
            addMisc(member, "ISC3iUnit");
            member.setC3NetIdSelf();
        }
        close.setC3NetId(farAway);
        assertEquals(Identification.FULL, identify(farAway, target));
    }

    @Test
    void contactsAreKnownToTheServerAndCanBeAttacked() {
        mek(0, 0);
        Player viewer = game.getPlayer(0);
        BipedMek contact = mek(1, 60);
        BipedMek identified = mek(1, 30);
        BipedMek unseen = mek(1, 100);

        gameManager.resolveWhatPlayersCanSeeWhatUnits();

        assertFalse(contact.hasSeenEntity(viewer));
        assertTrue(contact.isVisualContact(viewer));
        assertTrue(contact.canBeTargetedBy(viewer));
        assertTrue(identified.hasSeenEntity(viewer));
        assertFalse(unseen.isVisualContact(viewer));
        assertFalse(unseen.canBeTargetedBy(viewer));
    }

    @Test
    void withoutTheOptionNothingChanges() throws Exception {
        enable(OptionsConstants.ADVANCED_HOUSE_VISUAL_SPOTTING, false);
        BipedMek observer = mek(0, 0);
        BipedMek target = mek(1, 50);
        WeaponMounted laser = addWeapon(observer, "ISLargeLaser");

        assertFalse(VisualSpottingRules.appliesTo(game, observer, target));
        assertEquals(60, game.getPlanetaryConditions().getVisualRange(observer, false));
        gameManager.resolveWhatPlayersCanSeeWhatUnits();
        assertTrue(target.hasSeenEntity(game.getPlayer(0)));
        assertFalse(target.isVisualContact(game.getPlayer(0)));
        target.setPosition(new Coords(2, 8));
        assertFalse(toHit(observer, laser, target).getDesc().contains("sensors"));
    }

    // endregion

    // region Woods and seismic sensors

    @Test
    void glowShowsThroughOneLevelOfWoods() {
        BipedMek observer = mek(0, 0);
        BipedMek target = mek(1, 8);

        game.setBoard(getBoard("WOODS"));
        assertFalse(LosEffects.calculateLOS(game, observer, target).canSee(), "three hexes of light woods");
        target.heat = 10;
        assertTrue(LosEffects.calculateLOS(game, observer, target).canSee());
        target.heat = 0;
        target.markWeaponFired(ROUND, VisualSpottingRules.WeaponSignature.HEAVY, false);
        assertTrue(LosEffects.calculateLOS(game, observer, target).canSee());
        target.setShutDown(true);
        assertFalse(LosEffects.calculateLOS(game, observer, target).canSee());
    }

    @Test
    void glowDoesNotShowThroughSmokeOrBuildings() {
        BipedMek observer = mek(0, 0);
        BipedMek target = mek(1, 8);
        target.heat = 20;
        for (String boardName : new String[] { "LIGHT_SMOKE", "HEAVY_SMOKE", "BUILDING" }) {
            game.setBoard(getBoard(boardName));
            assertFalse(LosEffects.calculateLOS(game, observer, target).canSee(), boardName);
        }
    }

    @Test
    void movementDecidesTheSeismicRange() {
        BipedMek mek = mek(1, 5);
        assertEquals(5, VisualSpottingRules.seismicRange(game, mek));
        mek.moved = EntityMovementType.MOVE_WALK;
        assertEquals(25, VisualSpottingRules.seismicRange(game, mek));
        mek.moved = EntityMovementType.MOVE_SPRINT;
        assertEquals(40, VisualSpottingRules.seismicRange(game, mek));
        mek.moved = EntityMovementType.MOVE_JUMP;
        assertEquals(60, VisualSpottingRules.seismicRange(game, mek));
        mek.moved = EntityMovementType.MOVE_NONE;
        mek.markWeaponFired(ROUND, VisualSpottingRules.WeaponSignature.STANDARD, true);
        assertEquals(60, VisualSpottingRules.seismicRange(game, mek), "missile launch");
    }

    // endregion

    // region Sensor-lock fire

    private ToHitData toHit(Entity attacker, WeaponMounted weapon, Entity target) {
        return new WeaponAttackAction(attacker.getId(), target.getId(), attacker.getEquipmentNum(weapon)).toHit(game);
    }

    @Test
    void targetsOnSensorsAreHarderToHit() throws Exception {
        enable(OptionsConstants.ADVANCED_TAC_OPS_SENSORS, true);
        BipedMek attacker = mek(0, 0);
        attacker.setNextSensor(new Sensor(Sensor.TYPE_MEK_RADAR));
        attacker.newRound(ROUND);
        WeaponMounted laser = addWeapon(attacker, "ISLargeLaser");
        BipedMek target = mek(1, 13);

        try (MockedStatic<Compute> compute = Mockito.mockStatic(Compute.class, Mockito.CALLS_REAL_METHODS)) {
            compute.when(() -> Compute.getSensorRangeBracket(any(), any(), any())).thenReturn(3);
            enable(OptionsConstants.ADVANCED_INCLUSIVE_SENSOR_RANGE, true);
            int visibleValue = toHit(attacker, laser, target).getValue();
            assertTrue(visibleValue < ToHitData.AUTOMATIC_FAIL, toHit(attacker, laser, target).getDesc());

            // Nothing sees the target any more, but the sensors still do
            compute.when(() -> Compute.inVisualRange(any(), any(), any())).thenReturn(false);
            compute.when(() -> Compute.inVisualRange(any(), any(LosEffects.class), any(), any())).thenReturn(false);
            ToHitData sensorLock = toHit(attacker, laser, target);
            assertEquals(visibleValue + 2, sensorLock.getValue(), sensorLock.getDesc());

            compute.when(() -> Compute.getSensorRangeBracket(any(), any(), any())).thenReturn(0);
            assertTrue(toHit(attacker, laser, target).getValue() >= ToHitData.AUTOMATIC_FAIL, "no contact at all");
        }
    }

    @Test
    void contactsInSightAreNotHarderToHit() throws Exception {
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE, true);
        BipedMek attacker = mek(0, 0);
        WeaponMounted laser = addWeapon(attacker, "ISLargeLaser");
        // A light vehicle at 28 hexes is a contact, a BattleMek is identified
        Tank contact = tank(20, 28);
        BipedMek identified = mek(1, 28);
        assertEquals(Identification.CONTACT, identify(attacker, contact));
        assertEquals(Identification.FULL, identify(attacker, identified));

        ToHitData toHitContact = toHit(attacker, laser, contact);
        assertTrue(toHitContact.getValue() < ToHitData.AUTOMATIC_FAIL, toHitContact.getDesc());
        assertEquals(toHit(attacker, laser, identified).getValue(), toHitContact.getValue(), toHitContact.getDesc());
    }

    // endregion

    private static void addMisc(Entity entity, String name) throws Exception {
        EquipmentType type = EquipmentType.get(name);
        assertTrue(type != null, name);
        entity.addEquipment(type, Mek.LOC_CENTER_TORSO);
    }
}
