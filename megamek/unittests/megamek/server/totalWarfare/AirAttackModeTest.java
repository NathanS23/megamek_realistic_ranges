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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.HashMap;
import java.util.Vector;

import megamek.common.GameBoardTestCase;
import megamek.common.HexTarget;
import megamek.common.Player;
import megamek.common.Report;
import megamek.common.TagInfo;
import megamek.common.ToHitData;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.board.Coords;
import megamek.common.compute.AirProxyRules;
import megamek.common.compute.Compute;
import megamek.common.enums.AirAttackMode;
import megamek.common.enums.GamePhase;
import megamek.common.equipment.BombLoadout;
import megamek.common.equipment.EquipmentType;
import megamek.common.equipment.WeaponMounted;
import megamek.common.equipment.enums.BombType.BombTypeEnum;
import megamek.common.game.Game;
import megamek.common.net.packets.Packet;
import megamek.common.options.OptionsConstants;
import megamek.common.units.BipedMek;
import megamek.common.units.Crew;
import megamek.common.units.CrewType;
import megamek.common.units.Entity;
import megamek.common.units.EntityMovementMode;
import megamek.common.units.EntityMovementType;
import megamek.common.units.IBomber;
import megamek.common.units.Tank;
import megamek.common.units.Targetable;
import megamek.common.units.VTOL;
import megamek.common.weapons.Weapon;
import megamek.common.weapons.handlers.WeaponHandler;
import megamek.server.Server;
import megamek.server.commands.AirModeCommand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** Tests the attack modes of AirProxy units and the /airmode command. */
class AirAttackModeTest extends GameBoardTestCase {

    private static final Coords PROXY_HEX = new Coords(20, 20);

    static {
        StringBuilder boardText = new StringBuilder("size 40 40\n");
        for (int y = 1; y <= 40; y++) {
            for (int x = 1; x <= 40; x++) {
                boardText.append(String.format("hex %02d%02d 0 \"\" \"\"%n", x, y));
            }
        }
        initializeBoard("AIR_MODE_BOARD", boardText.append("end").toString());
    }

    private TWGameManager gameManager;
    private Game game;
    private VTOL proxy;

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
        game.setBoard(getBoard("AIR_MODE_BOARD"));
        for (int id = 0; id < 2; id++) {
            Player player = new Player(id, "Player " + id);
            player.setTeam(id + 1);
            game.addPlayer(id, player);
        }
        game.setPhase(GamePhase.FIRING);
        proxy = vtol("AirProxy-MSF-42", 0, PROXY_HEX);
        proxy.setElevation(7);
    }

    private <T extends Entity> T deploy(T entity, int ownerId, Coords position) {
        entity.setGame(game);
        entity.setId(game.getNextEntityId());
        entity.setCrew(new Crew(CrewType.CREW));
        entity.getCrew().setGunnery(0, 0);
        entity.setOwner(game.getPlayer(ownerId));
        for (int location = 0; location < entity.locations(); location++) {
            entity.initializeArmor(40, location);
            entity.initializeInternal(20, location);
        }
        game.addEntity(entity);
        entity.setPosition(position);
        entity.setDeployed(true);
        return entity;
    }

    private VTOL vtol(String model, int ownerId, Coords position) {
        VTOL vtol = new VTOL();
        vtol.setChassis("Aircraft");
        vtol.setModel(model);
        vtol.setWeight(4);
        vtol.setMovementMode(EntityMovementMode.VTOL);
        vtol.setOriginalWalkMP(10);
        return deploy(vtol, ownerId, position);
    }

    /** Adds an enemy that did not move, so it has the modifier for an immobile or slow target in every test alike. */
    private BipedMek mek(Coords position) {
        BipedMek mek = new BipedMek();
        mek.setChassis("Mek");
        mek.setModel("");
        mek.setWeight(50);
        mek.setOriginalWalkMP(4);
        return deploy(mek, 1, position);
    }

    private WeaponMounted addWeapon(String name) throws Exception {
        return (WeaponMounted) proxy.addEquipment(EquipmentType.get(name), Tank.LOC_FRONT);
    }

    private void loadBombs(BombTypeEnum type, int count) {
        BombLoadout loadout = new BombLoadout();
        loadout.addBombs(type, count);
        proxy.setExtBombChoices(loadout);
        proxy.applyBombs();
        proxy.newRound(1);
    }

    private WeaponMounted bombAttack(String name) {
        return proxy.getWeaponList().stream()
              .filter(weapon -> weapon.getType().getInternalName().equals(name))
              .findFirst().orElseThrow();
    }

    private static HexTarget bombTarget(Coords position) {
        return new HexTarget(position, 0, Targetable.TYPE_HEX_AERO_BOMB);
    }

    private WeaponAttackAction attack(WeaponMounted weapon, Targetable target) {
        return new WeaponAttackAction(proxy.getId(), target.getTargetType(), target.getId(),
              proxy.getEquipmentNum(weapon));
    }

    private ToHitData toHit(WeaponMounted weapon, Targetable target) {
        return attack(weapon, target).toHit(game);
    }

    private static void assertPossible(ToHitData toHit) {
        assertTrue(toHit.getValue() < ToHitData.AUTOMATIC_FAIL, toHit.getDesc());
    }

    private static void assertImpossible(ToHitData toHit) {
        assertEquals(ToHitData.IMPOSSIBLE, toHit.getValue(), toHit.getDesc());
    }

    private void setMode(AirAttackMode mode, int elevation) {
        proxy.setElevation(elevation);
        proxy.setAirAttackMode(mode);
    }

    private void tag(int taggerOwner, Targetable target, boolean missed) {
        VTOL tagger = vtol("Spotter", taggerOwner, new Coords(1, 1));
        game.addTagInfo(new TagInfo(tagger.getId(), target.getTargetType(), target, missed));
    }

    // region Command

    /** @return the answer to the player */
    private String airmode(int playerId, String arguments) {
        Server server = Mockito.mock(Server.class);
        Mockito.when(server.getPlayer(playerId)).thenReturn(game.getPlayer(playerId));
        new AirModeCommand(server, gameManager).run(playerId, ("/airmode " + arguments).trim().split("\\s+"));
        ArgumentCaptor<String> answer = ArgumentCaptor.forClass(String.class);
        Mockito.verify(server).sendServerChat(Mockito.eq(playerId), answer.capture());
        Mockito.verify(server, Mockito.never()).sendServerChat(anyString());
        assertFalse(answer.getValue().contains("!") || answer.getValue().isBlank(), answer.getValue());
        return answer.getValue();
    }

    @Test
    void commandChecksTheElevation() {
        assertLimits("strafe", AirAttackMode.STRAFE, 3, 7);
        assertLimits("strike", AirAttackMode.STRIKE, 5, 11);
        assertLimits("dive", AirAttackMode.DIVE_BOMB, 7, 11);
        assertLimits("bomb", AirAttackMode.ALTITUDE_BOMB, 3, 21);
    }

    private void assertLimits(String word, AirAttackMode mode, int minElevation, int maxElevation) {
        for (int elevation = 1; elevation <= 23; elevation++) {
            setMode(AirAttackMode.NONE, elevation);
            String answer = airmode(0, proxy.getId() + " " + word);
            boolean isAllowed = (elevation >= minElevation) && (elevation <= maxElevation);
            assertEquals(isAllowed ? mode : AirAttackMode.NONE, proxy.getAirAttackMode(),
                  word + " at elevation " + elevation);
            assertTrue(isAllowed || answer.contains("elevation " + minElevation + " to " + maxElevation), answer);
        }
    }

    @Test
    void commandUpdatesTheClientsAndShowsTheMode() {
        airmode(0, proxy.getId() + " STRIKE");
        assertEquals(AirAttackMode.STRIKE, proxy.getAirAttackMode());
        Mockito.verify(gameManager).entityUpdate(proxy.getId());

        String status = airmode(0, String.valueOf(proxy.getId()));
        assertTrue(status.contains("Strike") && status.contains("altitude 3") && status.contains("elevation 7"),
              status);
        airmode(0, "none");
        assertEquals(AirAttackMode.NONE, proxy.getAirAttackMode(), "finds the only proxy without an ID");
    }

    @Test
    void commandNeedsAProxyOfThePlayer() {
        VTOL standard = vtol("H-7", 0, PROXY_HEX);
        standard.setElevation(7);
        airmode(0, standard.getId() + " strike");
        assertEquals(AirAttackMode.NONE, standard.getAirAttackMode());
        assertEquals(0, standard.getLowAltitudeLevel());

        airmode(1, proxy.getId() + " strike");
        assertEquals(AirAttackMode.NONE, proxy.getAirAttackMode(), "another player's proxy");
        game.getPlayer(1).setGameMaster(true);
        airmode(1, proxy.getId() + " strike");
        assertEquals(AirAttackMode.STRIKE, proxy.getAirAttackMode(), "gamemaster");

        airmode(0, proxy.getId() + " loop");
        airmode(0, proxy.getId() + " strafe now");
        airmode(0, "999 strafe");
        vtol("AirProxy-2", 0, PROXY_HEX);
        airmode(0, "strafe");
        assertEquals(AirAttackMode.STRIKE, proxy.getAirAttackMode(), "not valid, or not clear which proxy");
    }

    @Test
    void modeCannotChangeAfterAnAttack() throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        setMode(AirAttackMode.STRIKE, 7);
        game.addAction(attack(laser, mek(PROXY_HEX.translated(0, 3))));
        airmode(0, "strafe");
        assertEquals(AirAttackMode.STRIKE, proxy.getAirAttackMode(), "declared");

        gameManager.resolveOnlyWeaponAttacks();
        assertTrue(proxy.hasMadeAirAttack());
        airmode(0, "strafe");
        assertEquals(AirAttackMode.STRIKE, proxy.getAirAttackMode(), "resolved");
    }

    @Test
    void clientAddsTheSelectedUnit() {
        AirModeCommand.Request request = AirModeCommand.Request.parse("/airmode strafe".split(" "));
        assertNotNull(request);
        assertNull(request.unitId());
        assertEquals("/airmode 7 strafe", new AirModeCommand.Request(7, request.mode()).toMessage());
        assertEquals("/airmode 7", new AirModeCommand.Request(7, null).toMessage());
    }

    @Test
    void modeIsSentWithTheUnit() throws Exception {
        setMode(AirAttackMode.DIVE_BOMB, 9);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(proxy);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            VTOL received = (VTOL) in.readObject();
            assertEquals(AirAttackMode.DIVE_BOMB, received.getAirAttackMode());
            assertEquals(4, received.getLowAltitudeLevel());
        }
    }

    // endregion

    // region To-hit

    @Test
    void strafeAndStrikeReplaceTheAttackerMovement() throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        BipedMek mek = mek(PROXY_HEX.translated(0, 3));
        proxy.moved = EntityMovementType.MOVE_VTOL_RUN;
        setMode(AirAttackMode.NONE, 7);
        int targetModifiers = mekTargetModifiers(mek);

        setMode(AirAttackMode.STRAFE, 7);
        ToHitData strafe = toHit(laser, mek);
        assertEquals(4 + targetModifiers, strafe.getValue(), strafe.getDesc());
        assertTrue(strafe.getDesc().contains("Air-to-Ground Strafe"), strafe.getDesc());
        assertFalse(strafe.getDesc().contains("attacker ran"), strafe.getDesc());

        setMode(AirAttackMode.STRIKE, 7);
        ToHitData strike = toHit(laser, mek);
        assertEquals(2 + targetModifiers, strike.getValue(), strike.getDesc());
        assertTrue(strike.getDesc().contains("Air-to-Ground Strike"), strike.getDesc());

        mek.moved = EntityMovementType.MOVE_RUN;
        mek.delta_distance = 6;
        int movingTarget = Compute.getTargetMovementModifier(game, mek.getId()).getValue();
        assertTrue(movingTarget > 0);
        assertEquals(2 + movingTarget, toHit(laser, mek).getValue(), "target movement still counts");
    }

    private int mekTargetModifiers(BipedMek mek) {
        return Compute.getTargetMovementModifier(game, mek.getId()).getValue();
    }

    @Test
    void sameClusterIsShortRange() throws Exception {
        // Its long range is 3, less than the elevation of the proxy
        WeaponMounted flamer = addWeapon("ISFlamer");
        WeaponMounted lrm = addWeapon("ISLRM5");
        proxy.addEquipment(EquipmentType.get("IS Ammo LRM-5"), Tank.LOC_BODY);
        proxy.loadAllWeapons();
        BipedMek mek = mek(PROXY_HEX.translated(0, 8));
        setMode(AirAttackMode.STRIKE, 11);
        int expected = 2 + mekTargetModifiers(mek);
        assertEquals(expected, toHit(flamer, mek).getValue(), toHit(flamer, mek).getDesc());
        assertEquals(expected, toHit(lrm, mek).getValue(), toHit(lrm, mek).getDesc());

        setMode(AirAttackMode.STRIKE, 5);
        assertEquals(expected, toHit(lrm, mek).getValue(), "no minimum range: " + toHit(lrm, mek).getDesc());

        // The next cluster uses the normal range brackets: 9 hexes + 5 elevation levels
        mek.setPosition(PROXY_HEX.translated(0, 9));
        assertEquals(ToHitData.AUTOMATIC_FAIL, toHit(flamer, mek).getValue(), "out of range");
        assertEquals(expected + 2, toHit(lrm, mek).getValue(), "medium range: " + toHit(lrm, mek).getDesc());
        game.getOptions().getOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_FLAT_RANGE_MODIFIERS).setValue(true);
        assertEquals(expected + 1, toHit(lrm, mek).getValue(), "flattened: " + toHit(lrm, mek).getDesc());
    }

    @Test
    void attacksNeedTheRightAltitude() throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        BipedMek mek = mek(PROXY_HEX.translated(0, 3));
        setMode(AirAttackMode.STRAFE, 7);
        assertPossible(toHit(laser, mek));
        proxy.setElevation(9);
        assertImpossible(toHit(laser, mek));
    }

    @Test
    void vtolsAreGroundTargetsButAircraftAreNot() throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        VTOL enemyVtol = vtol("H-7", 1, PROXY_HEX.translated(0, 3));
        enemyVtol.setElevation(5);
        VTOL enemyProxy = vtol("AirProxy-2", 1, PROXY_HEX.translated(0, 3));
        setMode(AirAttackMode.STRIKE, 7);
        assertPossible(toHit(laser, enemyVtol));
        assertTrue(toHit(laser, enemyVtol).getDesc().contains("Air-to-Ground Strike"));
        assertImpossible(toHit(laser, enemyProxy));
    }

    @Test
    void strafingWeaponsFollowTheStrafingRules() throws Exception {
        WeaponMounted machineGun = addWeapon("ISMachine Gun");
        proxy.addEquipment(EquipmentType.get("IS Ammo MG - Full"), Tank.LOC_BODY);
        WeaponMounted ppc = addWeapon("ISPPC");
        proxy.loadAllWeapons();
        BipedMek mek = mek(PROXY_HEX.translated(0, 3));
        setMode(AirAttackMode.STRAFE, 7);
        assertImpossible(toHit(machineGun, mek));
        assertPossible(toHit(ppc, mek));

        game.getOptions().getOption(OptionsConstants.ADVANCED_COMBAT_HOUSE_STRAFE_BURST_WEAPONS_ONLY).setValue(true);
        assertPossible(toHit(machineGun, mek));
        assertImpossible(toHit(ppc, mek));
    }

    // endregion

    // region Several targets

    /** Declares an attack at the first hex and returns the secondary target modifier for the second one. */
    private int secondaryModifier(WeaponMounted weapon, Coords first, Coords second) {
        game.clearActions();
        game.addAction(attack(weapon, mek(first)));
        ToHitData toHit = Compute.getSecondaryTargetMod(game, proxy, mek(second));
        return (toHit == null) ? 0 : toHit.getValue();
    }

    @Test
    void strafingAlongALineHasNoSecondaryTargets() throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        Coords start = PROXY_HEX.translated(0, 1);
        setMode(AirAttackMode.STRAFE, 7);
        for (int direction = 0; direction < 6; direction++) {
            assertEquals(0, secondaryModifier(laser, start, start.translated(direction, 4)), "dir " + direction);
            assertEquals(1, secondaryModifier(laser, start, start.translated(direction, 5)), "too long");
        }
        assertEquals(1, secondaryModifier(laser, start, start.translated(0, 1).translated(1, 1)), "not a line");
        assertEquals(1, secondaryModifier(laser, PROXY_HEX.translated(0, 8), PROXY_HEX.translated(0, 9)),
              "outside the cluster");

        setMode(AirAttackMode.NONE, 7);
        assertEquals(1, secondaryModifier(laser, start, start.translated(0, 1)), "without a mode");
    }

    @Test
    void strafingChecksAllTargets() throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        Coords start = PROXY_HEX.translated(0, 1);
        setMode(AirAttackMode.STRAFE, 7);
        game.addAction(attack(laser, mek(start)));
        game.addAction(attack(addWeapon("ISMediumLaser"), mek(start.translated(0, 2))));
        BipedMek onLine = mek(start.translated(0, 4));
        BipedMek offLine = mek(start.translated(1, 2));
        assertNull(Compute.getSecondaryTargetMod(game, proxy, onLine));
        assertNotNull(Compute.getSecondaryTargetMod(game, proxy, offLine));
    }

    @Test
    void strikesHaveOneTarget() throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        WeaponMounted otherLaser = addWeapon("ISMediumLaser");
        BipedMek first = mek(PROXY_HEX.translated(0, 3));
        BipedMek second = mek(PROXY_HEX.translated(0, 4));
        setMode(AirAttackMode.STRIKE, 7);
        game.addAction(attack(laser, first));
        assertPossible(toHit(otherLaser, first));
        assertImpossible(toHit(otherLaser, second));
        game.addAction(attack(otherLaser, second));
        assertPossible(toHit(laser, first));
    }

    // endregion

    // region Bombs

    @Test
    void bombingModifiersAndTag() {
        loadBombs(BombTypeEnum.HE, 5);
        HexTarget target = bombTarget(PROXY_HEX.translated(2, 8));
        WeaponMounted dive = bombAttack(IBomber.DIVE_BOMB_ATTACK);
        WeaponMounted altitude = bombAttack(IBomber.ALT_BOMB_ATTACK);

        setMode(AirAttackMode.DIVE_BOMB, 7);
        ToHitData diveBomb = toHit(dive, target);
        assertEquals(2, diveBomb.getValue(), diveBomb.getDesc());
        assertImpossible(toHit(altitude, target));
        assertImpossible(toHit(dive, bombTarget(PROXY_HEX.translated(2, 9))));

        for (int level = 1; level <= 10; level++) {
            setMode(AirAttackMode.ALTITUDE_BOMB, AirProxyRules.elevationForAltitude(level));
            assertEquals(level, toHit(altitude, target).getValue(), toHit(altitude, target).getDesc());
        }

        tag(1, target, false);
        tag(0, target, true);
        assertEquals(10, toHit(altitude, target).getValue(), "an enemy's TAG and a miss do not count");
        tag(0, mek(target.getPosition()), false);
        assertEquals(8, toHit(altitude, target).getValue(), "unit in the hex is marked");
        setMode(AirAttackMode.DIVE_BOMB, 7);
        assertEquals(0, toHit(dive, target).getValue(), toHit(dive, target).getDesc());
        setMode(AirAttackMode.NONE, 7);
        assertImpossible(toHit(dive, target));
    }

    private static void setAbility(Entity entity, String ability, Object value) {
        entity.getCrew().getOptions().getOption(ability).setValue(value);
    }

    @Test
    void goldenGooseHelpsStrikesAndBombs() throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        BipedMek mek = mek(PROXY_HEX.translated(0, 3));
        loadBombs(BombTypeEnum.HE, 5);
        HexTarget hex = bombTarget(PROXY_HEX.translated(2, 8));
        WeaponMounted dive = bombAttack(IBomber.DIVE_BOMB_ATTACK);
        WeaponMounted altitude = bombAttack(IBomber.ALT_BOMB_ATTACK);
        int mekModifiers = mekTargetModifiers(mek);
        setAbility(proxy, OptionsConstants.GUNNERY_GOLDEN_GOOSE, true);

        setMode(AirAttackMode.STRIKE, 7);
        assertEquals(1 + mekModifiers, toHit(laser, mek).getValue(), toHit(laser, mek).getDesc());
        setMode(AirAttackMode.STRAFE, 7);
        assertEquals(4 + mekModifiers, toHit(laser, mek).getValue(), "no bonus for strafing");
        setMode(AirAttackMode.DIVE_BOMB, 7);
        assertEquals(0, toHit(dive, hex).getValue(), toHit(dive, hex).getDesc());
        setMode(AirAttackMode.ALTITUDE_BOMB, AirProxyRules.elevationForAltitude(5));
        assertEquals(3, toHit(altitude, hex).getValue(), toHit(altitude, hex).getDesc());
    }

    @Test
    void humanTroTreatsProxiesAsAircraft() {
        TWDamageManager damageManager = new TWDamageManager(gameManager, game);
        BipedMek attacker = mek(PROXY_HEX.translated(0, 3));
        VTOL realVtol = vtol("Test", 0, PROXY_HEX.translated(0, 5));

        setAbility(attacker, OptionsConstants.MISC_HUMAN_TRO, Crew.HUMAN_TRO_AERO);
        assertEquals(1, damageManager.calcCritBonus(attacker, proxy, 5, false));
        assertEquals(0, damageManager.calcCritBonus(attacker, realVtol, 5, false));

        setAbility(attacker, OptionsConstants.MISC_HUMAN_TRO, Crew.HUMAN_TRO_VEE);
        assertEquals(0, damageManager.calcCritBonus(attacker, proxy, 5, false));
        assertEquals(1, damageManager.calcCritBonus(attacker, realVtol, 5, false));
    }

    private int clusterModifier(WeaponMounted weapon, Targetable target) throws Exception {
        return new WeaponHandler(new ToHitData(), attack(weapon, target), game, gameManager) {
            int modifier() {
                return getClusterModifiers(false);
            }
        }.modifier();
    }

    @Test
    void sandblasterUsesShortRangeOnAttackRuns() throws Exception {
        // Its normal ranges are 3/6/9, less than the elevation of the proxy
        WeaponMounted srm = addWeapon("ISSRM6");
        proxy.addEquipment(EquipmentType.get("IS Ammo SRM-6"), Tank.LOC_BODY);
        proxy.loadAllWeapons();
        BipedMek mek = mek(PROXY_HEX.translated(0, 8));
        setAbility(proxy, OptionsConstants.GUNNERY_SANDBLASTER, srm.getType().getName());

        setMode(AirAttackMode.NONE, 11);
        assertEquals(2, clusterModifier(srm, mek), "no attack run: the real distance counts");
        setMode(AirAttackMode.STRIKE, 11);
        assertEquals(4, clusterModifier(srm, mek), "attack run in the cluster");
        mek.setPosition(PROXY_HEX.translated(0, 9));
        assertEquals(2, clusterModifier(srm, mek), "outside the cluster");
    }

    @Test
    void onlyProxiesCanAlwaysCarryBombs() {
        VTOL standard = vtol("H-7", 0, PROXY_HEX);
        assertTrue(proxy.isBomber());
        assertEquals(20, proxy.getMaxExtBombPoints());
        assertFalse(standard.isBomber());
        assertEquals(1, standard.getMaxExtBombPoints());
    }

    @Test
    void bombsScatterByAltitude() {
        Coords target = PROXY_HEX;
        for (int roll = 1; roll <= 6; roll++) {
            try (MockedStatic<Compute> compute = Mockito.mockStatic(Compute.class, Mockito.CALLS_REAL_METHODS)) {
                int fixedRoll = roll;
                compute.when(() -> Compute.d6(1)).thenReturn(fixedRoll);
                setMode(AirAttackMode.DIVE_BOMB, 11);
                assertEquals(target.translated(roll - 1, roll), AirProxyRules.scatterBomb(proxy, target, 0));
                setMode(AirAttackMode.ALTITUDE_BOMB, 5);
                assertEquals(roll, target.distance(AirProxyRules.scatterBomb(proxy, target, 0)), "altitude 2");
                setMode(AirAttackMode.ALTITUDE_BOMB, 21);
                assertEquals(roll + 8, target.distance(AirProxyRules.scatterBomb(proxy, target, 0)), "altitude 10");
            }
        }
    }

    @Test
    void missedBombDamagesTheHexWhereItLands() {
        loadBombs(BombTypeEnum.HE, 1);
        Coords aim = PROXY_HEX.translated(2, 3);
        BipedMek[] ring = new BipedMek[6];
        for (int direction = 0; direction < 6; direction++) {
            ring[direction] = mek(aim.translated(direction, direction + 1));
        }
        BipedMek atAim = mek(aim);
        setMode(AirAttackMode.ALTITUDE_BOMB, 5);
        proxy.getCrew().setGunnery(20, 0);
        WeaponMounted weapon = bombAttack(IBomber.ALT_BOMB_ATTACK);
        WeaponAttackAction attack = attack(weapon, bombTarget(aim));
        BombLoadout payload = new BombLoadout();
        payload.addBombs(BombTypeEnum.HE, 1);
        HashMap<String, BombLoadout> payloads = new HashMap<>();
        payloads.put("internal", new BombLoadout());
        payloads.put("external", payload);
        attack.setBombPayloads(payloads);

        try (MockedStatic<Compute> compute = Mockito.mockStatic(Compute.class, Mockito.CALLS_REAL_METHODS)) {
            compute.when(() -> Compute.d6(1)).thenReturn(3);
            var handler = ((Weapon) weapon.getType()).fire(attack, game, gameManager);
            assertNotNull(handler);
            handler.handle(GamePhase.FIRING, new Vector<>());
        }

        // A 3 for the direction and the distance: 3 hexes to the south-east
        int fullArmor = proxy.getArmor(Tank.LOC_FRONT) * atAim.locations();
        assertEquals(fullArmor, atAim.getTotalArmor(), "missed");
        for (int direction = 0; direction < 6; direction++) {
            assertEquals(direction == 2, ring[direction].getTotalArmor() < fullArmor, "direction " + direction);
        }
    }

    // endregion

    // region End phase

    private void assertEndPhase(AirAttackMode mode, boolean hasAttacked, int elevation, int expectedElevation) {
        setMode(mode, elevation);
        proxy.setMadeAirAttack(hasAttacked);
        gameManager.clearReports();
        gameManager.resolveAirAttackRuns();

        String description = mode + " at elevation " + elevation;
        assertEquals(expectedElevation, proxy.getElevation(), description);
        assertEquals(AirAttackMode.NONE, proxy.getAirAttackMode(), description);
        assertFalse(proxy.hasMadeAirAttack(), description);
        Vector<Report> reports = gameManager.getMainPhaseReport();
        assertEquals((expectedElevation < elevation) ? 1 : 0, reports.size(), description);
        if (!reports.isEmpty()) {
            String text = reports.get(0).text();
            assertTrue(text.contains("now at elevation " + expectedElevation) && !text.contains("<data>"), text);
        }
    }

    @Test
    void attackRunsCostAltitudeInTheEndPhase() {
        assertEndPhase(AirAttackMode.STRIKE, true, 11, 9);
        assertEndPhase(AirAttackMode.STRIKE, true, 5, 3);
        assertEndPhase(AirAttackMode.DIVE_BOMB, true, 11, 7);
        assertEndPhase(AirAttackMode.DIVE_BOMB, true, 7, 3);
        assertEndPhase(AirAttackMode.STRAFE, true, 7, 7);
        assertEndPhase(AirAttackMode.ALTITUDE_BOMB, true, 21, 21);
        assertEndPhase(AirAttackMode.STRIKE, false, 11, 11);
        // The gamemaster moved it after the attack
        assertEndPhase(AirAttackMode.DIVE_BOMB, true, 5, 3);
        assertEndPhase(AirAttackMode.STRIKE, true, 1, 1);
    }

    @Test
    void onlyAttacksThatWereMadeCostAltitude() throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        BipedMek mek = mek(PROXY_HEX.translated(0, 3));
        setMode(AirAttackMode.STRIKE, 7);
        game.addAction(attack(laser, mek));
        proxy.setElevation(13);
        gameManager.resolveOnlyWeaponAttacks();
        assertFalse(proxy.hasMadeAirAttack(), "too high, so the attack is not possible");

        proxy.setElevation(7);
        // The refused attack also marked the weapon as fired
        laser.setUsedThisRound(false);
        game.addAction(attack(laser, mek));
        gameManager.resolveOnlyWeaponAttacks();
        gameManager.resolveAirAttackRuns();
        assertEquals(5, proxy.getElevation());
    }

    // endregion

    // region Stray shots

    /** Fires at the first unit with a roll that always misses, and finds out whether the next unit is attacked. */
    private boolean strayShotReaches(AirAttackMode mode, Coords targetHex, Coords otherHex) throws Exception {
        WeaponMounted laser = addWeapon("ISLargeLaser");
        setMode(mode, 7);
        BipedMek target = mek(targetHex);
        mek(otherHex);
        game.addAction(attack(laser, target));
        gameManager.resolveOnlyWeaponAttacks();
        WeaponHandler handler = (WeaponHandler) game.getAttacksVector().getFirst();
        handler.toHit = new ToHitData(13, "always misses");
        Vector<Report> reports = new Vector<>();
        handler.handle(GamePhase.FIRING, reports);
        assertEquals(target.getTotalOArmor(), target.getTotalArmor());
        return reports.stream().anyMatch(report -> report.messageId == 3427);
    }

    @ParameterizedTest
    @EnumSource(value = AirAttackMode.class, names = { "NONE", "STRAFE", "STRIKE" })
    void missedShotsReachOtherUnitsInTheHex(AirAttackMode mode) throws Exception {
        Coords hex = PROXY_HEX.translated(0, 3);
        assertTrue(strayShotReaches(mode, hex, hex));
    }

    // endregion
}
