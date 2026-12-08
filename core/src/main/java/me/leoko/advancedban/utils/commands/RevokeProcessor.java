package me.leoko.advancedban.utils.commands;

import me.leoko.advancedban.Universal;
import me.leoko.advancedban.manager.MessageManager;
import me.leoko.advancedban.manager.PunishmentManager;
import me.leoko.advancedban.manager.UUIDManager;
import me.leoko.advancedban.utils.Command;
import me.leoko.advancedban.utils.Punishment;
import me.leoko.advancedban.utils.PunishmentType;

import java.util.List;
import java.util.function.Consumer;

import static me.leoko.advancedban.utils.CommandUtils.normalizeIpLiteral;

public class RevokeProcessor implements Consumer<Command.CommandInput> {
    private PunishmentType type;

    public RevokeProcessor(PunishmentType type) {
        this.type = type;
    }

    @Override
    public void accept(Command.CommandInput input) {
        String name = input.getPrimary();

        String target = type == PunishmentType.BAN ? normalizeIpLiteral(name) : null;
        boolean ipTarget = target != null;
        if (!ipTarget) {
            target = UUIDManager.get().getUUID(name);
        }

        List<Punishment> punishments = PunishmentManager.get()
                .getAccountPunishments(target, ipTarget ? null : name, type, true);
        if (punishments.isEmpty()) {
            MessageManager.sendMessage(input.getSender(), "Un" + type.getName() + ".NotPunished",
                    true, "NAME", name);
            return;
        }

        final String operator = Universal.get().getMethods().getName(input.getSender());
        boolean deleted = punishments.size() == 1
                ? punishments.get(0).deleteChecked(operator, false, true)
                : Punishment.deleteAllChecked(punishments, operator, false, true);
        if (!deleted) {
            return;
        }
        MessageManager.sendMessage(input.getSender(), "Un" + type.getName() + ".Done",
                true, "NAME", name);
    }
}
