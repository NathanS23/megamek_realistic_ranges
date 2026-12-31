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
package megamek.common.loaders;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import megamek.common.equipment.AmmoType;
import megamek.common.equipment.MiscMounted;
import megamek.common.equipment.MiscType;
import megamek.common.equipment.Mounted;
import megamek.common.equipment.WeaponType;
import megamek.common.units.Aero;
import megamek.common.units.Entity;
import megamek.common.units.VTOL;
import megamek.common.util.BuildingBlock;

/**
 * Creates the unit file of an AirProxy that carries the weapons of a fighter, so that nobody has to copy them by hand.
 *
 * @see megamek.common.compute.AirProxyRules
 */
public final class AirProxyFile {

    private static final int CRUISE_MP = 99;
    private static final int WEIGHT = 4;
    /** Enough armor to outlast any attack, as the damage counts for the aircraft on the other map. */
    private static final int[] ARMOR = { 500, 500, 500, 500, 1 };
    private static final String[] BLOCKS = { "Body", "Front", "Right", "Left", "Rear", "Rotor" };

    private AirProxyFile() {}

    /**
     * Writes the file of a proxy.
     *
     * @param fighter   an aerospace or conventional fighter
     * @param directory where to write the file; it is created if necessary
     *
     * @return the new file, which replaces an older one for the same fighter
     */
    public static File write(Entity fighter, File directory) throws EntitySavingException {
        BuildingBlock block = createBlock(fighter);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new EntitySavingException("Could not create the folder " + directory);
        }
        String name = fighter.getChassis() + ' ' + modelFor(fighter);
        File file = new File(directory, name.replaceAll("[^\\p{L}\\p{N} ().'-]", "_") + ".blk");
        block.writeBlockFile(file);
        if (!file.isFile()) {
            throw new EntitySavingException("Could not write the file " + file);
        }
        return file;
    }

    private static String modelFor(Entity fighter) {
        return (VTOL.AIR_PROXY_PREFIX + '-' + fighter.getModel()).replaceAll("-$", "");
    }

    static BuildingBlock createBlock(Entity fighter) throws EntitySavingException {
        if (!fighter.isFighter() || fighter.isCapitalFighter()) {
            throw new EntitySavingException(fighter.getShortNameRaw() + " is not a fighter");
        }
        BuildingBlock original = BLKFile.getBlock(fighter);
        BuildingBlock block = new BuildingBlock();
        block.createNewBlock();
        block.writeBlockData("UnitType", "VTOL");
        block.writeBlockData("Name", fighter.getChassis());
        block.writeBlockData("Model", modelFor(fighter));
        block.writeBlockData("year", fighter.getYear());
        block.writeBlockData("type", original.getDataAsString("type"));
        block.writeBlockData("motion_type", "VTOL");
        block.writeBlockData("cruiseMP", CRUISE_MP);
        block.writeBlockData("engine_type", BLKFile.FUSION);
        block.writeBlockData("armor_type", 0);
        block.writeBlockData("armor_tech_rating", 3);
        block.writeBlockData("armor_tech_level", 1);
        block.writeBlockData("armor", ARMOR);
        Map<String, List<String>> equipment = equipmentOf(fighter);
        for (String name : BLOCKS) {
            block.writeBlockData(name + " Equipment", equipment.getOrDefault(name, List.of()));
        }
        block.writeBlockData("source", "Custom");
        block.writeBlockData("tonnage", (double) WEIGHT);
        return block;
    }

    private static Map<String, List<String>> equipmentOf(Entity fighter) {
        Map<String, List<String>> equipment = new TreeMap<>();
        for (Mounted<?> mounted : fighter.getEquipment()) {
            if ((mounted.getLocation() == Entity.LOC_NONE) || !isUsefulForProxy(mounted)) {
                continue;
            }
            List<String> block = equipment.computeIfAbsent(blockFor(mounted), name -> new ArrayList<>());
            block.add(line(mounted));
            // These link to the weapon before them
            mounted.getEnhancements().forEach(enhancement -> block.add(line(enhancement)));
        }
        return equipment;
    }

    /** Heat sinks, fuel and the like do nothing for a proxy, because the aircraft tracks them. */
    private static boolean isUsefulForProxy(Mounted<?> mounted) {
        if (mounted instanceof MiscMounted misc) {
            return misc.getType().hasFlag(MiscType.F_TARGETING_COMPUTER)
                  || misc.getType().hasFlag(MiscType.F_ECM)
                  || misc.getType().hasFlag(MiscType.F_BAP);
        }
        return (mounted.getType() instanceof WeaponType) || (mounted.getType() instanceof AmmoType);
    }

    private static String blockFor(Mounted<?> mounted) {
        return switch (mounted.getLocation()) {
            case Aero.LOC_NOSE, Aero.LOC_WINGS -> "Front";
            case Aero.LOC_LEFT_WING -> mounted.isRearMounted() ? "Rear" : "Left";
            case Aero.LOC_RIGHT_WING -> mounted.isRearMounted() ? "Rear" : "Right";
            case Aero.LOC_AFT -> "Rear";
            default -> "Body";
        };
    }

    private static String line(Mounted<?> mounted) {
        String name = mounted.getType().getInternalName();
        return mounted.getType().isVariableSize() ? (name + ":SIZE:" + mounted.getSize()) : name;
    }
}
