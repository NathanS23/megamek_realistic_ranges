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
package megamek.common.enums;

import java.util.Arrays;
import java.util.Locale;

import jakarta.annotation.Nullable;
import megamek.client.ui.Messages;
import megamek.common.compute.AirProxyRules;

/**
 * The ways in which the aircraft behind an AirProxy can attack the ground (Total Warfare). The player selects the mode
 * with the /airmode command.
 *
 * @see AirProxyRules
 */
public enum AirAttackMode {
    /** No attack run. The proxy attacks like before, with a single air-to-ground modifier. */
    NONE("none", 0, Integer.MAX_VALUE, 0),
    STRAFE("strafe", 1, 3, 0),
    STRIKE("strike", 2, 5, 1),
    DIVE_BOMB("dive", 3, 5, 2),
    ALTITUDE_BOMB("bomb", 1, 10, 0);

    private final String command;
    private final int minAltitude;
    private final int maxAltitude;
    private final int altitudeLoss;

    AirAttackMode(String command, int minAltitude, int maxAltitude, int altitudeLoss) {
        this.command = command;
        this.minAltitude = minAltitude;
        this.maxAltitude = maxAltitude;
        this.altitudeLoss = altitudeLoss;
    }

    /** @return the word that selects this mode in the /airmode command */
    public String getCommand() {
        return command;
    }

    /** @return the mode with the given command word, or {@code null} if there is none */
    public static @Nullable AirAttackMode parse(String command) {
        String word = command.toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(mode -> mode.command.equals(word)).findFirst().orElse(null);
    }

    public String getDisplayName() {
        return Messages.getString("AirAttackMode." + name());
    }

    /** @return {@code true} if this mode drops bombs and does not fire weapons */
    public boolean isBombing() {
        return (this == DIVE_BOMB) || (this == ALTITUDE_BOMB);
    }

    /** @return the number of altitude levels that the aircraft loses at the end of a turn in which it attacked */
    public int getAltitudeLoss() {
        return altitudeLoss;
    }

    /** @return the lowest elevation of the proxy at which this mode can be used */
    public int getMinElevation() {
        return (this == NONE) ? 0 : AirProxyRules.elevationForAltitude(minAltitude);
    }

    /** @return the highest elevation of the proxy at which this mode can be used */
    public int getMaxElevation() {
        return (this == NONE) ? Integer.MAX_VALUE : AirProxyRules.elevationForAltitude(maxAltitude);
    }

    public boolean isAllowedAt(int elevation) {
        return (this == NONE) || ((elevation >= getMinElevation()) && (elevation <= getMaxElevation()));
    }

    /** @return a text that explains where this mode can be used */
    public String describeLimits() {
        return Messages.getString("AirAttackMode.limits", getDisplayName(), minAltitude, maxAltitude,
              getMinElevation(), getMaxElevation());
    }
}
