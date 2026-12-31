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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import megamek.common.CriticalSlot;
import megamek.common.GameBoardTestCase;
import megamek.common.HitData;
import megamek.common.Player;
import megamek.common.TechConstants;
import megamek.common.ToHitData;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.board.Coords;
import megamek.common.compute.AirProxyRules;
import megamek.common.compute.Compute;
import megamek.common.compute.ComputeArc;
import megamek.common.enums.GamePhase;
import megamek.common.equipment.Engine;
import megamek.common.equipment.EquipmentType;
import megamek.common.equipment.Mounted;
import megamek.common.equipment.WeaponMounted;
import megamek.common.game.Game;
import megamek.common.loaders.AirProxyFile;
import megamek.common.loaders.EntitySavingException;
import megamek.common.loaders.MekFileParser;
import megamek.common.net.packets.Packet;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Aero;
import megamek.common.units.AeroSpaceFighter;
import megamek.common.units.BipedMek;
import megamek.common.units.Crew;
import megamek.common.units.CrewType;
import megamek.common.units.Entity;
import megamek.common.units.EntityMovementMode;
import megamek.common.units.EntityMovementType;
import megamek.common.units.Mek;
import megamek.common.units.Tank;
import megamek.common.units.VTOL;
import megamek.server.Server;
import megamek.server.commands.AirProxyCommand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** Tests the rules for AirProxy units, and that other VTOLs do not get them. */
class AirProxyRulesTest extends GameBoardTestCase {

    private static final int ALTITUDE = 3;
    private static final int ELEVATION = 7;
    private static final Coords PROXY_HEX = new Coords(15, 15);
    private static final int[] SIDES = { ToHitData.SIDE_FRONT, ToHitData.SIDE_REAR, ToHitData.SIDE_LEFT,
                                         ToHitData.SIDE_RIGHT };

    static {
        StringBuilder boardText = new StringBuilder("size 30 30\n");
        for (int y = 1; y <= 30; y++) {
            for (int x = 1; x <= 30; x++) {
                boardText.append(String.format("hex %02d%02d 0 \"\" \"\"%n", x, y));
            }
        }
        initializeBoard("AIR_PROXY_BOARD", boardText.append("end").toString());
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
        game.setBoard(getBoard("AIR_PROXY_BOARD"));
        for (int id = 0; id < 2; id++) {
            Player player = new Player(id, "Player " + id);
            player.setTeam(id + 1);
            game.addPlayer(id, player);
        }
        game.setPhase(GamePhase.FIRING);
    }

    private <T extends Entity> T deploy(T entity, int ownerId, Coords position) {
        entity.setGame(game);
        entity.setId(game.getNextEntityId());
        entity.setCrew(new Crew(CrewType.SINGLE));
        entity.getCrew().setGunnery(0, 0);
        entity.setOwner(game.getPlayer(ownerId));
        game.addEntity(entity);
        entity.setPosition(position);
        entity.setDeployed(true);
        return entity;
    }

    private VTOL vtol(String model, int ownerId) {
        VTOL vtol = new VTOL();
        vtol.setChassis("Aircraft");
        vtol.setModel(model);
        vtol.setWeight(20);
        vtol.setMovementMode(EntityMovementMode.VTOL);
        vtol.setOriginalWalkMP(10);
        for (int location = 0; location < vtol.locations(); location++) {
            vtol.initializeArmor(100, location);
            vtol.initializeInternal(5, location);
        }
        deploy(vtol, ownerId, PROXY_HEX);
        vtol.setElevation(ELEVATION);
        return vtol;
    }

    private VTOL proxy(int ownerId) {
        return vtol("AirProxy-MSF-42", ownerId);
    }

    private BipedMek mek(int ownerId, Coords position) {
        BipedMek mek = new BipedMek();
        mek.setChassis("Mek");
        mek.setModel("");
        mek.setWeight(50);
        mek.setOriginalWalkMP(4);
        for (int location = 0; location < mek.locations(); location++) {
            mek.initializeArmor(40, location);
            mek.initializeInternal(20, location);
        }
        return deploy(mek, ownerId, position);
    }

    private static WeaponMounted addWeapon(Entity entity, String name, int location) throws Exception {
        return (WeaponMounted) entity.addEquipment(EquipmentType.get(name), location);
    }

    private ToHitData toHit(Entity attacker, WeaponMounted weapon, Entity target) {
        return new WeaponAttackAction(attacker.getId(), target.getId(), attacker.getEquipmentNum(weapon)).toHit(game);
    }

    // region Identification and hit locations

    @Test
    void onlyModelsWithThePrefixAreProxies() {
        assertTrue(vtol("AirProxy-MSF-42", 0).isAirProxy());
        assertFalse(vtol("H-7", 0).isAirProxy());
        assertFalse(vtol("Not an AirProxy", 0).isAirProxy());
        assertFalse(new VTOL().isAirProxy(), "no model");
    }

    @Test
    void proxiesNeverTakeRotorHits() {
        VTOL proxy = proxy(0);
        VTOL standard = vtol("H-7", 0);
        for (int side : SIDES) {
            Set<Integer> standardLocations = new HashSet<>();
            for (int i = 0; i < 1000; i++) {
                HitData hit = proxy.rollHitLocation(ToHitData.HIT_NORMAL, side);
                assertTrue((hit.getLocation() >= Tank.LOC_FRONT) && (hit.getLocation() <= Tank.LOC_REAR));
                assertEquals(HitData.EFFECT_NONE, hit.getEffect());
                standardLocations.add(standard.rollHitLocation(ToHitData.HIT_NORMAL, side).getLocation());
            }
            assertTrue(standardLocations.contains(VTOL.LOC_ROTOR), "other VTOLs still take rotor hits");
        }
    }

    @Test
    void proxiesUseTheFighterHitTable() {
        VTOL proxy = proxy(0);
        // F = front, R = right, L = left, A = rear; one letter for each roll from 2 to 12
        assertHitTable(proxy, ToHitData.SIDE_FRONT, "FFFRFFLFFFF");
        assertHitTable(proxy, ToHitData.SIDE_REAR, "AAARAALAAAA");
        assertHitTable(proxy, ToHitData.SIDE_LEFT, "FLFLLLLAAAA");
        assertHitTable(proxy, ToHitData.SIDE_RIGHT, "FRFRRRRAAAA");
    }

    private static void assertHitTable(VTOL proxy, int side, String expected) {
        StringBuilder locations = new StringBuilder();
        try (MockedStatic<Compute> compute = Mockito.mockStatic(Compute.class, Mockito.CALLS_REAL_METHODS)) {
            for (int roll = 2; roll <= 12; roll++) {
                int fixedRoll = roll;
                compute.when(() -> Compute.d6(2)).thenReturn(fixedRoll);
                locations.append(switch (proxy.rollHitLocation(ToHitData.HIT_NORMAL, side).getLocation()) {
                    case Tank.LOC_FRONT -> 'F';
                    case Tank.LOC_RIGHT -> 'R';
                    case Tank.LOC_LEFT -> 'L';
                    case Tank.LOC_REAR -> 'A';
                    default -> '?';
                });
            }
        }
        assertEquals(expected, locations.toString());
    }

    // endregion

    // region Damage

    @Test
    void proxiesIgnoreMotiveDamageAndRotorCriticals() {
        VTOL proxy = proxy(0);
        VTOL standard = vtol("H-7", 0);
        int[] rotorCriticals = { VTOL.CRIT_ROTOR_DAMAGE, VTOL.CRIT_FLIGHT_STABILIZER, VTOL.CRIT_ROTOR_DESTROYED };
        for (VTOL vtol : new VTOL[] { proxy, standard }) {
            gameManager.vehicleMotiveDamage(vtol, 0);
            for (int critical : rotorCriticals) {
                gameManager.applyCriticalHit(vtol, VTOL.LOC_ROTOR,
                      new CriticalSlot(CriticalSlot.TYPE_SYSTEM, critical), false, 0, false);
            }
        }

        assertEquals(0, proxy.getMotiveDamage());
        assertFalse(proxy.isStabiliserHit(VTOL.LOC_ROTOR));
        assertEquals(10, proxy.getWalkMP());
        assertEquals(ELEVATION, proxy.getElevation());
        assertTrue(standard.getMotiveDamage() > 0);
        assertEquals(0, standard.getElevation(), "other VTOLs still crash");
    }

    @Test
    void engineAndPilotHitsDoNotBringProxiesDown() {
        VTOL proxy = proxy(0);
        proxy.getCrew().setPiloting(12, 0);
        for (int critical : new int[] { VTOL.CRIT_PILOT, Tank.CRIT_ENGINE }) {
            gameManager.applyCriticalHit(proxy, Tank.LOC_FRONT, new CriticalSlot(CriticalSlot.TYPE_SYSTEM, critical),
                  false, 0, false);
        }

        assertEquals(ELEVATION, proxy.getElevation());
        assertFalse(proxy.isDestroyed() || proxy.isDoomed());
    }

    // endregion

    // region Combat

    @Test
    void proxiesHaveNoTargetMovementModifier() {
        VTOL proxy = proxy(1);
        VTOL standard = vtol("H-7", 1);
        assertEquals(0, Compute.getTargetMovementModifier(game, proxy.getId()).getValue());
        assertEquals(1, Compute.getTargetMovementModifier(game, standard.getId()).getValue());

        proxy.moved = EntityMovementType.MOVE_VTOL_RUN;
        proxy.delta_distance = 12;
        assertEquals(0, Compute.getTargetMovementModifier(game, proxy.getId()).getValue());
    }

    @Test
    void groundFireAddsTheAngleOfAttack() throws Exception {
        VTOL proxy = proxy(1);
        VTOL standard = vtol("H-7", 1);
        BipedMek mek = mek(0, PROXY_HEX.translated(3, 6));
        WeaponMounted laser = addWeapon(mek, "ISLargeLaser", Mek.LOC_CENTER_TORSO);

        // The attacker is to the south, so a proxy that faces north shows its aft
        int[] expectedModifiers = { 0, 2, 2, 1, 2, 2 };
        int[] expectedSides = { ToHitData.SIDE_REAR, ToHitData.SIDE_RIGHT, ToHitData.SIDE_RIGHT,
                                ToHitData.SIDE_FRONT, ToHitData.SIDE_LEFT, ToHitData.SIDE_LEFT };
        proxy.setFacing(0);
        int aftValue = toHit(mek, laser, proxy).getValue();
        assertTrue(aftValue < ToHitData.AUTOMATIC_FAIL, toHit(mek, laser, proxy).getDesc());
        standard.setFacing(0);
        int standardValue = toHit(mek, laser, standard).getValue();
        for (int facing = 0; facing < 6; facing++) {
            proxy.setFacing(facing);
            ToHitData toHit = toHit(mek, laser, proxy);
            assertEquals(expectedSides[facing], toHit.getSideTable(), "facing " + facing);
            assertEquals(aftValue + expectedModifiers[facing], toHit.getValue(), toHit.getDesc());
            standard.setFacing(facing);
            assertEquals(standardValue, toHit(mek, laser, standard).getValue(), "other VTOLs have no such modifier");
        }
    }

    @Test
    void sameClusterCountsOnlyTheElevation() throws Exception {
        VTOL proxy = proxy(1);
        VTOL standard = vtol("H-7", 1);
        BipedMek mek = mek(0, PROXY_HEX);
        WeaponMounted laser = addWeapon(mek, "ISMediumLaser", Mek.LOC_CENTER_TORSO);
        for (int distance = 0; distance <= 12; distance++) {
            mek.setPosition(PROXY_HEX.translated(3, distance));
            int expected = (distance <= 8) ? ELEVATION : distance + ELEVATION;
            assertEquals(expected, Compute.effectiveDistance(game, mek, proxy), "distance " + distance);
            assertEquals(expected, Compute.effectiveWeaponDistance(game, mek, laser, proxy));
            assertEquals(expected, Compute.effectiveDistance(game, proxy, mek), "also when the proxy attacks");
            assertEquals(distance, Compute.effectiveDistance(game, mek, standard), "other VTOLs");
        }
    }

    @Test
    void proxiesAttackTheGroundAtPlusTwo() throws Exception {
        VTOL proxy = proxy(0);
        VTOL standard = vtol("H-7", 0);
        VTOL otherProxy = proxy(1);
        BipedMek mek = mek(1, PROXY_HEX.translated(0, 3));
        WeaponMounted laser = addWeapon(proxy, "ISLargeLaser", Tank.LOC_FRONT);

        assertEquals(2, Compute.getAttackerMovementModifier(game, proxy, mek).getValue());
        assertEquals(0, Compute.getAttackerMovementModifier(game, standard, mek).getValue());
        assertEquals(0, Compute.getAttackerMovementModifier(game, proxy, otherProxy).getValue());
        ToHitData toHit = toHit(proxy, laser, mek);
        assertTrue(toHit.getValue() < ToHitData.AUTOMATIC_FAIL, toHit.getDesc());
        assertTrue(toHit.getDesc().contains("air-to-ground"), toHit.getDesc());

        proxy.moved = EntityMovementType.MOVE_VTOL_WALK;
        assertEquals(2, Compute.getAttackerMovementModifier(game, proxy, mek).getValue(), "does not add up");
    }

    // endregion

    // region Shutdown and gamemaster tools

    @Test
    void shutDownProxiesHoverButOtherVTOLsComeDown() {
        VTOL proxy = proxy(0);
        VTOL standard = vtol("H-7", 0);
        proxy.performManualShutdown();
        standard.performManualShutdown();

        gameManager.resolveShutdownCrashes();

        assertEquals(ELEVATION, proxy.getElevation());
        assertFalse(proxy.isDestroyed() || proxy.isDoomed());
        assertEquals(100, proxy.getArmor(Tank.LOC_FRONT));
        assertEquals(0, standard.getElevation());
    }

    @Test
    void shutDownProxiesAreBlind() throws Exception {
        game.getOptions().getOption(OptionsConstants.ADVANCED_TAC_OPS_SENSORS).setValue(true);
        VTOL proxy = deploy(template(), 0, PROXY_HEX);
        proxy.setElevation(ELEVATION);
        BipedMek enemy = mek(1, PROXY_HEX.translated(2, 5));
        BipedMek enemyBelow = mek(1, PROXY_HEX);
        proxy.newRound(1);
        assertTrue(Compute.canSee(game, proxy, enemy));
        assertTrue(Compute.getMaxVisualRange(proxy, false) > 0);
        assertTrue(Compute.getSensorRangeByBracket(game, proxy, enemy, null) > 0);

        proxy.performManualShutdown();

        assertFalse(Compute.canSee(game, proxy, enemy));
        assertFalse(Compute.canSee(game, proxy, enemyBelow));
        assertEquals(0, Compute.getMaxVisualRange(proxy, false));
        assertEquals(0, Compute.getMaxVisualRange(proxy, true));
        assertEquals(0, Compute.getSensorRangeByBracket(game, proxy, enemy, null));
        assertEquals(0, Compute.getSensorRanges(game, proxy).maxSensorRange);

        proxy.performManualStartup();
        assertTrue(Compute.canSee(game, proxy, enemy));
    }

    @Test
    void shutDownProxiesCanBeMovedByTheGamemaster() {
        VTOL proxy = proxy(0);
        VTOL standard = vtol("H-7", 0);
        proxy.performManualShutdown();

        runCommand(true, proxy, "10", "12", "5", "4");
        assertEquals(new Coords(9, 11), proxy.getPosition());
        assertEquals(11, proxy.getElevation());
        assertEquals(4, proxy.getFacing());
        assertTrue(proxy.isShutDown());
        assertFalse(proxy.fixElevation(), "the elevation is valid");

        runCommand(true, proxy, "11", "12", "0");
        assertEquals(new Coords(10, 11), proxy.getPosition());
        assertEquals(1, proxy.getElevation());
        assertEquals(4, proxy.getFacing(), "facing is optional");

        runCommand(true, proxy, "31", "12", "5");
        runCommand(false, proxy, "1", "1", "5");
        runCommand(true, standard, "1", "1", "5");
        assertEquals(new Coords(10, 11), proxy.getPosition(), "off the board, or not a gamemaster");
        assertEquals(PROXY_HEX, standard.getPosition(), "not a proxy");
    }

    private void runCommand(boolean isGameMaster, Entity unit, String... arguments) {
        game.getPlayer(0).setGameMaster(isGameMaster);
        Server server = Mockito.mock(Server.class);
        Mockito.when(server.getGameManager()).thenReturn(gameManager);
        Mockito.when(server.getPlayer(0)).thenReturn(game.getPlayer(0));
        String[] allArguments = new String[arguments.length + 2];
        allArguments[0] = "/airProxy";
        allArguments[1] = String.valueOf(unit.getId());
        System.arraycopy(arguments, 0, allArguments, 2, arguments.length);
        new AirProxyCommand(server, gameManager).run(0, allArguments);
    }

    @Test
    void movingAProxyRefreshesDoubleBlind() {
        VTOL proxy = proxy(0);
        gameManager.airProxyUpdate(proxy);
        Mockito.verify(gameManager, Mockito.never()).entityAllUpdate();

        game.getOptions().getOption(OptionsConstants.ADVANCED_DOUBLE_BLIND).setValue(true);
        gameManager.airProxyUpdate(proxy);
        Mockito.verify(gameManager).entityAllUpdate();
    }

    // endregion

    // region Template

    private static VTOL template() throws Exception {
        return (VTOL) new MekFileParser(new File("docs/Customization/AirProxy/AirProxy-Template.blk")).getEntity();
    }

    @Test
    void templateLoads() throws Exception {
        VTOL template = template();
        assertTrue(template.isAirProxy());
        assertEquals("AirProxy-Template", template.getModel());
        assertEquals(0, template.calculateBattleValue());
        assertEquals(0, template.calculateBattleValue(true, true));
        assertEquals(99, template.getWalkMP());
        assertEquals(149, template.getRunMP());
        for (int location = Tank.LOC_FRONT; location <= Tank.LOC_REAR; location++) {
            assertEquals(500, template.getArmor(location));
        }
        assertEquals(1, template.getArmor(VTOL.LOC_ROTOR));
        assertEquals(ELEVATION, AirProxyRules.elevationForAltitude(ALTITUDE));
    }

    private static AeroSpaceFighter fighter() throws Exception {
        AeroSpaceFighter fighter = new AeroSpaceFighter();
        fighter.setChassis("Test Fighter");
        fighter.setModel("TF-1/A");
        fighter.setWeight(50);
        fighter.setYear(3060);
        fighter.setTechLevel(TechConstants.T_IS_TW_NON_BOX);
        fighter.setMovementMode(EntityMovementMode.AERODYNE);
        fighter.setEngine(new Engine(200, Engine.NORMAL_ENGINE, 0));
        fighter.setArmorType(EquipmentType.T_ARMOR_STANDARD);
        fighter.setArmorTechLevel(TechConstants.T_IS_TW_NON_BOX);
        Mounted<?> lrm = fighter.addEquipment(EquipmentType.get("ISLRM20"), Aero.LOC_NOSE);
        Mounted<?> artemis = fighter.addEquipment(EquipmentType.get("ISArtemisIV"), Aero.LOC_NOSE);
        artemis.setLinked(lrm);
        fighter.addEquipment(EquipmentType.get("ISERPPC"), Aero.LOC_LEFT_WING);
        fighter.addEquipment(EquipmentType.get("ISERPPC"), Aero.LOC_RIGHT_WING);
        fighter.addEquipment(EquipmentType.get("ISMediumLaser"), Aero.LOC_LEFT_WING, true);
        fighter.addEquipment(EquipmentType.get("ISMediumLaser"), Aero.LOC_AFT);
        fighter.addEquipment(EquipmentType.get("ISDoubleHeatSink"), Aero.LOC_FUSELAGE);
        fighter.addEquipment(EquipmentType.get("IS Ammo LRM-20 Artemis-capable"), Aero.LOC_FUSELAGE);
        return fighter;
    }

    @Test
    void aProxyIsMadeFromAFighter(@TempDir File directory) throws Exception {
        File file = AirProxyFile.write(fighter(), new File(directory, "AirProxy"));
        VTOL proxy = (VTOL) new MekFileParser(file).getEntity();

        assertEquals("Test Fighter AirProxy-TF-1/A", proxy.getShortNameRaw());
        assertTrue(proxy.isAirProxy());
        assertEquals(0, proxy.calculateBattleValue());
        assertFalse(proxy.getFailedEquipment().hasNext());
        VTOL template = template();
        assertEquals(template.getWalkMP(), proxy.getWalkMP());
        for (int location = 0; location < template.locations(); location++) {
            assertEquals(template.getArmor(location), proxy.getArmor(location));
        }
        List<String> weapons = proxy.getWeaponList().stream()
              .map(weapon -> weapon.getType().getInternalName() + " " + weapon.getLocation())
              .toList();
        assertEquals(List.of("LRM 20 " + Tank.LOC_FRONT, "ISERPPC " + Tank.LOC_RIGHT, "ISERPPC " + Tank.LOC_LEFT,
              "Medium Laser " + Tank.LOC_REAR, "Medium Laser " + Tank.LOC_REAR), weapons);
        WeaponMounted lrm = proxy.getWeaponList().getFirst();
        assertEquals(1, lrm.getEnhancements().size());
        assertEquals(1, proxy.getAmmo().size());
        assertEquals(1, proxy.getMisc().size(), "no heat sinks");
    }

    @Test
    void wingWeaponsOfAProxyFireForward() throws Exception {
        VTOL proxy = deploy(template(), 0, PROXY_HEX);
        VTOL vtol = deploy(vtol("Other", 0), 0, PROXY_HEX);
        for (VTOL unit : List.of(proxy, vtol)) {
            unit.setFacing(0);
            unit.setSecondaryFacing(0);
        }
        BipedMek ahead = mek(1, PROXY_HEX.translated(0, 10));
        BipedMek aheadLeft = mek(1, new Coords(PROXY_HEX.getX() - 3, PROXY_HEX.getY() - 10));
        BipedMek aheadRight = mek(1, new Coords(PROXY_HEX.getX() + 3, PROXY_HEX.getY() - 10));
        for (int location : new int[] { Tank.LOC_LEFT, Tank.LOC_RIGHT }) {
            int gun = proxy.getEquipmentNum(proxy.addEquipment(EquipmentType.get("ISERPPC"), location));
            int otherGun = vtol.getEquipmentNum(vtol.addEquipment(EquipmentType.get("ISERPPC"), location));
            boolean isLeft = location == Tank.LOC_LEFT;
            assertTrue(ComputeArc.isInArc(game, proxy.getId(), gun, ahead));
            assertEquals(isLeft, ComputeArc.isInArc(game, proxy.getId(), gun, aheadLeft));
            assertEquals(!isLeft, ComputeArc.isInArc(game, proxy.getId(), gun, aheadRight));
            assertFalse(ComputeArc.isInArc(game, vtol.getId(), otherGun, ahead));
        }
    }

    @Test
    void onlyFightersGetAProxy(@TempDir File directory) {
        assertThrows(EntitySavingException.class, () -> AirProxyFile.write(vtol("Other", 0), directory));
    }

    // endregion
}
