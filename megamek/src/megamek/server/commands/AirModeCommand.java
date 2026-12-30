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
package megamek.server.commands;

import java.util.List;
import java.util.stream.Stream;

import jakarta.annotation.Nullable;
import megamek.client.ui.Messages;
import megamek.common.Player;
import megamek.common.compute.AirProxyRules;
import megamek.common.enums.AirAttackMode;
import megamek.common.game.Game;
import megamek.common.units.Entity;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;

/**
 * Shows or selects how an AirProxy attacks the ground this turn. Its owner and gamemasters can use it. The client adds
 * the ID of the selected unit when the player leaves it out, because the server does not know the selection.
 *
 * @see AirAttackMode
 */
public class AirModeCommand extends ServerCommand {

    public static final String NAME = "airmode";

    private final TWGameManager gameManager;

    /**
     * The arguments of the command.
     *
     * @param unitId the unit, or {@code null} if it was left out
     * @param mode   the new mode, or {@code null} to show the current mode
     */
    public record Request(@Nullable Integer unitId, @Nullable AirAttackMode mode) {

        /**
         * @param words the words of the message, starting with the command
         *
         * @return the arguments, or {@code null} if they are not valid
         */
        public static @Nullable Request parse(String[] words) {
            int next = 1;
            Integer unitId = null;
            if ((words.length > next) && words[next].matches("\\d{1,9}")) {
                unitId = Integer.valueOf(words[next]);
                next++;
            }
            AirAttackMode mode = null;
            if (words.length > next) {
                mode = AirAttackMode.parse(words[next]);
                if (mode == null) {
                    return null;
                }
                next++;
            }
            return (words.length == next) ? new Request(unitId, mode) : null;
        }

        public String toMessage() {
            return "/" + NAME + ((unitId == null) ? "" : " " + unitId)
                  + ((mode == null) ? "" : " " + mode.getCommand());
        }
    }

    public AirModeCommand(Server server, TWGameManager gameManager) {
        super(server, NAME, Messages.getString("AirModeCommand.help"));
        this.gameManager = gameManager;
    }

    @Override
    public void run(int connId, String[] args) {
        // Only the player who sent the command gets the answer, because others may not be able to see the aircraft
        server.sendServerChat(connId, execute(server.getPlayer(connId), Request.parse(args)));
    }

    private String execute(@Nullable Player player, @Nullable Request request) {
        if ((player == null) || (request == null)) {
            return getHelp();
        }
        Game game = gameManager.getGame();
        List<Entity> proxies = findProxies(game, player, request.unitId());
        if (proxies.size() != 1) {
            return Messages.getString("AirModeCommand.noUnit");
        }
        Entity proxy = proxies.get(0);
        AirAttackMode mode = request.mode();
        if (mode == null) {
            return Messages.getString("AirModeCommand.status", proxy.getDisplayName(),
                  proxy.getAirAttackMode().getDisplayName(), proxy.getLowAltitudeLevel(), proxy.getElevation());
        }
        if (proxy.hasMadeAirAttack() || AirProxyRules.hasDeclaredAttack(game, proxy)) {
            return Messages.getString("AirModeCommand.alreadyAttacked", proxy.getDisplayName());
        }
        if (!mode.isAllowedAt(proxy.getElevation())) {
            return mode.describeLimits() + " " + Messages.getString("AirModeCommand.position",
                  proxy.getDisplayName(), proxy.getLowAltitudeLevel(), proxy.getElevation());
        }
        proxy.setAirAttackMode(mode);
        // The clients calculate their to-hit numbers from this unit, so they need the new mode at once
        gameManager.entityUpdate(proxy.getId());
        return Messages.getString("AirModeCommand.success", proxy.getDisplayName(), mode.getDisplayName());
    }

    /** Finds the given unit, or without an ID all proxies of the player. */
    private static List<Entity> findProxies(Game game, Player player, @Nullable Integer unitId) {
        Stream<Entity> units = (unitId == null) ? game.getEntitiesVector().stream()
              : Stream.ofNullable(game.getEntity(unitId));
        return units.filter(unit -> AirProxyRules.isAirProxy(unit) && unit.isDeployed())
              .filter(unit -> player.equals(unit.getOwner()) || ((unitId != null) && player.isGameMaster()))
              .toList();
    }
}
