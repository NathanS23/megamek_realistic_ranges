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
package megamek.client.bot.princess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import java.util.HashMap;
import java.util.List;
import java.util.Vector;

import java.util.Map;
import megamek.common.GameBoardTestCase;
import megamek.common.Player;
import megamek.common.ToHitData;
import megamek.common.board.Coords;
import megamek.common.enums.GamePhase;
import megamek.common.equipment.EquipmentType;
import megamek.common.equipment.WeaponMounted;
import megamek.common.game.Game;
import megamek.common.moves.MovePath;
import megamek.common.options.OptionsConstants;
import megamek.common.planetaryConditions.Fog;
import megamek.common.units.BipedMek;
import megamek.common.units.Crew;
import megamek.common.units.CrewType;
import megamek.common.units.Entity;
import megamek.common.units.Mek;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests how Princess handles enemies that it has not identified under the visual spotting house rule. */
class PrincessVisualSpottingTest extends GameBoardTestCase {

    static {
        StringBuilder boardText = new StringBuilder("size 6 110\n");
        for (int y = 1; y <= 110; y++) {
            for (int x = 1; x <= 6; x++) {
                boardText.append(String.format("hex %02d%02d 0 \"\" \"\"%n", x, y));
            }
        }
        initializeBoard("PRINCESS_SPOTTING", boardText.append("end").toString());
    }

    private Game game;
    private Princess princess;
    private Player bot;

    @BeforeAll
    static void beforeAll() {
        EquipmentType.initializeTypes();
    }

    @BeforeEach
    void beforeEach() {
        princess = spy(new Princess("Princess", "localhost", 0));
        game = princess.getGame();
        game.setBoard(getBoard("PRINCESS_SPOTTING"));
        for (int id = 0; id < 2; id++) {
            Player player = new Player(id, "Player " + id);
            player.setTeam(id + 1);
            game.addPlayer(id, player);
        }
        bot = game.getPlayer(0);
        doReturn(bot).when(princess).getLocalPlayer();
        princess.initializePathRankers();
        game.setPhase(GamePhase.FIRING);
        game.setCurrentRound(1);
        enable(OptionsConstants.ADVANCED_DOUBLE_BLIND);
        enable(OptionsConstants.ADVANCED_HOUSE_VISUAL_SPOTTING);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
    }

    private void enable(String option) {
        game.getOptions().getOption(option).setValue(true);
    }

    private BipedMek mek(int ownerId, int row, double weight) {
        BipedMek mek = spy(new BipedMek());
        mek.setChassis("Mek");
        mek.setModel("");
        mek.setWeight(weight);
        mek.setOriginalWalkMP(4);
        mek.setGame(game);
        mek.setId(game.getNextEntityId());
        mek.setCrew(new Crew(CrewType.SINGLE));
        mek.getCrew().setGunnery(0, 0);
        mek.setOwner(game.getPlayer(ownerId));
        for (int location = 0; location < mek.locations(); location++) {
            mek.initializeArmor(1, location);
            mek.initializeInternal(1, location);
        }
        game.addEntity(mek);
        mek.setPosition(new Coords(2, row));
        mek.setFacing((row == 0) ? 3 : 0);
        mek.setSecondaryFacing(mek.getFacing());
        mek.setDeployed(true);
        return mek;
    }

    private void makeContact(Entity enemy) {
        enemy.setVisualContactOf(new Vector<>(List.of(bot)));
        enemy.addBeenDetectedBy(bot);
    }

    private static WeaponMounted addWeapon(Entity entity, String name) throws Exception {
        WeaponMounted weapon = (WeaponMounted) entity.addEquipment(EquipmentType.get(name), Mek.LOC_CENTER_TORSO);
        return weapon;
    }

    private static void assertArmorWasNotRead(BipedMek enemy) {
        verify(enemy, never()).getArmor(anyInt());
        verify(enemy, never()).getArmor(anyInt(), anyBoolean());
        verify(enemy, never()).getTotalArmor();
        verify(enemy, never()).calculateBattleValue();
        verify(enemy, never()).getWeaponList();
    }

    @Test
    void firesAtAContactAtSixtyHexesWithoutPenalty() throws Exception {
        enable(OptionsConstants.ADVANCED_COMBAT_TAC_OPS_RANGE);
        BipedMek shooter = mek(0, 0, 50);
        WeaponMounted gauss = addWeapon(shooter, "ISLightGaussRifle");
        shooter.addEquipment(EquipmentType.get("ISLightGauss Ammo"), Mek.LOC_LEFT_TORSO);
        shooter.loadAllWeapons();
        BipedMek enemy = mek(1, 60, 50);
        makeContact(enemy);
        clearInvocations(enemy);
        FireControl fireControl = princess.getFireControl(shooter);

        FiringPlan plan = fireControl.getBestFiringPlan(shooter, princess.getHonorUtil(), game,
              new HashMap<>(Map.of(gauss, 0.0)));

        assertNotNull(plan);
        assertEquals(1, plan.size());
        assertEquals(enemy, plan.getFirst().getTarget());
        assertEquals(gauss, plan.getFirst().getWeapon());
        ToHitData toHit = plan.getFirst().getToHit();
        assertFalse(toHit.getDesc().contains("sensors"), toHit.getDesc());
        assertArmorWasNotRead(enemy);

        int contactValue = toHit.getValue();
        enemy.addBeenSeenBy(bot);
        assertEquals(contactValue, fireControl.buildWeaponFireInfo(shooter, enemy, gauss, gauss.getLinkedAmmo(), game,
              false).getToHit().getValue(), "the same as for an identified enemy");
    }

    @Test
    void addsTwoForAnEnemyThatOnlyShowsOnSensors() throws Exception {
        BipedMek shooter = mek(0, 0, 50);
        WeaponMounted laser = addWeapon(shooter, "ISLargeLaser");
        BipedMek enemy = mek(1, 25, 50);
        FireControl fireControl = princess.getFireControl(shooter);
        makeContact(enemy);
        // In heavy fog the shooter only sees the enemy while it is hot
        game.getPlanetaryConditions().setFog(Fog.FOG_HEAVY);
        enemy.heat = 10;
        int visibleValue = guess(fireControl, shooter, enemy, laser).getValue();

        enemy.heat = 0;
        enemy.setVisualContactOf(new Vector<>());
        ToHitData sensorLock = guess(fireControl, shooter, enemy, laser);

        assertTrue(sensorLock.getDesc().contains("sensors"), sensorLock.getDesc());
        assertEquals(visibleValue + 2, sensorLock.getValue(), sensorLock.getDesc());
    }

    private ToHitData guess(FireControl fireControl, Entity shooter, Entity enemy, WeaponMounted weapon) {
        return fireControl.guessToHitModifierForWeapon(shooter, null, enemy, null, weapon, null, game);
    }

    @Test
    void estimatesUnidentifiedEnemiesByWeightClass() {
        BipedMek light = mek(1, 60, 25);
        BipedMek assault = mek(1, 60, 100);
        assertEquals(EnemyEstimates.hitPoints(light, bot), EnemyEstimates.hitPoints(assault, bot),
              "the weight class of a sensor return is not known");

        makeContact(light);
        makeContact(assault);
        clearInvocations(light, assault);
        assertTrue(EnemyEstimates.hitPoints(light, bot) < EnemyEstimates.hitPoints(assault, bot));
        assertTrue(EnemyEstimates.battleValue(light, bot) < EnemyEstimates.battleValue(assault, bot));
        FireControl fireControl = princess.getFireControl(mek(0, 0, 50));
        double lightThreat = fireControl.calcTargetPotentialDamage(light);
        assertTrue(lightThreat > 0);
        assertTrue(lightThreat < fireControl.calcTargetPotentialDamage(assault));
        assertArmorWasNotRead(light);
        assertArmorWasNotRead(assault);

        light.addBeenSeenBy(bot);
        assertEquals(light.getTotalArmor() + light.getTotalInternal(), EnemyEstimates.hitPoints(light, bot));
    }

    @Test
    void movesProbesTowardUnidentifiedEnemies() throws Exception {
        BipedMek scout = mek(0, 0, 50);
        BipedMek enemy = mek(1, 90, 50);
        makeContact(enemy);
        BasicPathRanker ranker = (BasicPathRanker) princess.getPathRanker(PathRanker.PathRankerType.Basic);
        assertEquals(0, scoutingMod(ranker, scout, enemy, 20), "not a scout");

        scout.addEquipment(EquipmentType.get("BeagleActiveProbe"), Mek.LOC_CENTER_TORSO);
        assertEquals(BasicPathRanker.SCOUTING_BONUS, scoutingMod(ranker, scout, enemy, 20), "identifies the enemy");
        double near = scoutingMod(ranker, scout, enemy, 5);
        double far = scoutingMod(ranker, scout, enemy, 0);
        assertTrue((near > far) && (far > 0) && (near < BasicPathRanker.SCOUTING_BONUS), near + " and " + far);

        enemy.addBeenSeenBy(bot);
        assertEquals(0, scoutingMod(ranker, scout, enemy, 20), "already identified");
    }

    private double scoutingMod(BasicPathRanker ranker, Entity scout, Entity enemy, int row) {
        scout.setPosition(new Coords(2, row));
        return ranker.calculateScoutingMod(scout, new MovePath(game, scout), List.of(enemy), game);
    }
}
