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
import java.util.Optional;

import megamek.client.ui.Messages;
import megamek.common.board.Coords;
import megamek.common.compute.AirProxyRules;
import megamek.common.units.Entity;
import megamek.server.Server;
import megamek.server.commands.arguments.Argument;
import megamek.server.commands.arguments.Arguments;
import megamek.server.commands.arguments.CoordXArgument;
import megamek.server.commands.arguments.CoordYArgument;
import megamek.server.commands.arguments.IntegerArgument;
import megamek.server.commands.arguments.OptionalIntegerArgument;
import megamek.server.commands.arguments.UnitArgument;
import megamek.server.totalWarfare.TWGameManager;

/**
 * Puts an AirProxy in another hex at the elevation that matches the altitude of its aircraft, and optionally turns
 * it. This works in any phase and also while the proxy is shut down. Other units cannot be moved this way.
 */
public class AirProxyCommand extends GamemasterServerCommand {

    public static final String UNIT_ID = "unitID";
    public static final String X = "x";
    public static final String Y = "y";
    public static final String ALTITUDE = "altitude";
    public static final String FACING = "facing";

    private static final int MAX_ALTITUDE = 10;

    public AirProxyCommand(Server server, TWGameManager gameManager) {
        super(server, gameManager, "airProxy", Messages.getString("Gamemaster.cmd.airProxy.help"),
              Messages.getString("Gamemaster.cmd.airProxy.longName"));
    }

    @Override
    public List<Argument<?>> defineArguments() {
        return List.of(new UnitArgument(UNIT_ID, Messages.getString("Gamemaster.cmd.airProxy.unitID")),
              new CoordXArgument(X, Messages.getString("Gamemaster.cmd.x")),
              new CoordYArgument(Y, Messages.getString("Gamemaster.cmd.y")),
              new IntegerArgument(ALTITUDE, Messages.getString("Gamemaster.cmd.airProxy.altitude"), 0, MAX_ALTITUDE),
              new OptionalIntegerArgument(FACING, Messages.getString("Gamemaster.cmd.airProxy.facing"), 0, 5));
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void runCommand(int connId, Arguments args) {
        Entity entity = gameManager.getGame().getEntity((int) args.get(UNIT_ID).getValue());
        if ((entity == null) || !entity.isDeployed() || (entity.getPosition() == null)) {
            server.sendServerChat(connId, Messages.getString("Gamemaster.cmd.missingUnit"));
            return;
        }
        if (!AirProxyRules.isAirProxy(entity)) {
            server.sendServerChat(connId, Messages.getString("Gamemaster.cmd.airProxy.notAProxy",
                  entity.getDisplayName()));
            return;
        }
        Coords position = new Coords((int) args.get(X).getValue() - 1, (int) args.get(Y).getValue() - 1);
        if (!gameManager.getGame().getBoard(entity).contains(position)) {
            server.sendServerChat(connId, Messages.getString("Gamemaster.cmd.error.outOfBounds"));
            return;
        }

        entity.setPosition(position);
        entity.setElevation(AirProxyRules.elevationForAltitude((int) args.get(ALTITUDE).getValue()));
        ((Optional<Integer>) args.get(FACING).getValue()).ifPresent(facing -> {
            entity.setFacing(facing);
            entity.setSecondaryFacing(facing);
        });
        gameManager.airProxyUpdate(entity);
        // Only to the gamemaster, because the players may not be able to see the aircraft
        server.sendServerChat(connId, Messages.getString("Gamemaster.cmd.airProxy.success", entity.getDisplayName(),
              position.getBoardNum(), entity.getElevation()));
    }
}
