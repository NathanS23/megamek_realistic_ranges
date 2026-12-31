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
package megamek.client.ui.entityreadout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.Collectors;

import megamek.common.Player;
import megamek.common.equipment.EquipmentType;
import megamek.common.game.Game;
import megamek.common.options.OptionsConstants;
import megamek.common.units.AeroSpaceFighter;
import megamek.common.units.BipedMek;
import megamek.common.units.Crew;
import megamek.common.units.CrewType;
import megamek.common.units.Entity;
import megamek.common.units.Mek;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests that the unit summary shows the longer weapon ranges of the house rules. */
class LongerRangesReadoutTest {

    private Game game;

    @BeforeAll
    static void beforeAll() {
        EquipmentType.initializeTypes();
    }

    @BeforeEach
    void beforeEach() {
        game = new Game();
        game.addPlayer(0, new Player(0, "Player"));
    }

    private <T extends Entity> T prepare(T entity) {
        entity.setGame(game);
        entity.setId(game.getNextEntityId());
        entity.setChassis("Test");
        entity.setModel("");
        entity.setCrew(new Crew(CrewType.SINGLE));
        entity.setOwner(game.getPlayer(0));
        game.addEntity(entity);
        return entity;
    }

    private void enable(String option) {
        game.getOptions().getOption(option).setValue(true);
    }

    private static String ranges(Entity entity) {
        return ReadoutUtils.getLongerRanges(entity).stream()
              .map(ViewElement::toPlainText)
              .collect(Collectors.joining("\n"));
    }

    private static void assertRow(String text, String... columns) {
        String pattern = String.join("\\s+", columns);
        assertTrue(text.lines().anyMatch(line -> line.strip().matches(pattern)), pattern + "\n" + text);
    }

    @Test
    void groundUnitsShowDoubledRanges() throws Exception {
        BipedMek mek = prepare(new BipedMek());
        mek.addEquipment(EquipmentType.get("ISLargeLaser"), Mek.LOC_CENTER_TORSO);
        mek.addEquipment(EquipmentType.get("ISLargeLaser"), Mek.LOC_LEFT_TORSO);
        assertEquals("", ranges(mek), "normal ranges");

        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);
        assertRow(ranges(mek), "Large Laser", "1-10", "11-20", "21-30", "-");
        assertEquals(1, ranges(mek).lines().filter(line -> line.contains("Large Laser")).count());

        enable(OptionsConstants.ADVANCED_COMBAT_TAC_OPS_RANGE);
        assertRow(ranges(mek), "Large Laser", "1-10", "11-20", "21-30", "31-40");
    }

    @Test
    void aircraftShowTheAerospaceBrackets() throws Exception {
        AeroSpaceFighter fighter = prepare(new AeroSpaceFighter());
        fighter.setAltitude(5);
        fighter.addEquipment(EquipmentType.get("ISERLargeLaser"), AeroSpaceFighter.LOC_NOSE);
        fighter.addEquipment(EquipmentType.get("ISLightGaussRifle"), AeroSpaceFighter.LOC_NOSE);
        fighter.addEquipment(EquipmentType.get("ISLRM10"), AeroSpaceFighter.LOC_NOSE);
        fighter.addEquipment(EquipmentType.get("ISSRM6"), AeroSpaceFighter.LOC_NOSE);
        enable(OptionsConstants.ADVANCED_COMBAT_HOUSE_DOUBLE_WEAPON_RANGE);

        String text = ranges(fighter);

        assertRow(text, "ER Large Laser", "1-9", "10-18", "19-30", "-");
        assertRow(text, "Light Gauss Rifle", "1-9", "10-18", "19-30", "31-38");
        assertRow(text, "LRM 10", "1-12", "13-24", "25-40", "-");
        assertRow(text, "SRM 6", "1-12", "-", "-", "-");
    }
}
