package fr.novadev.novaprofil.data;

import fr.novadev.novaprofil.api.ProfileDataHandler;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

/** Solde Vault. L'argent reçu hors ligne va au dernier profil sélectionné. */
public final class EconomyHandler implements ProfileDataHandler {

    private final double startingBalance;
    private final boolean ecoSeparated;

    /** {@code ecoSeparated} : eco range déjà ses données, donc l'argent d'EcoBits, par profil. */
    public EconomyHandler(double startingBalance, boolean ecoSeparated) {
        this.startingBalance = startingBalance;
        this.ecoSeparated = ecoSeparated;
    }

    @Override
    public String key() {
        return "economy";
    }

    @Override
    public boolean external() {
        return true;
    }

    @Override
    public String save(Player player) {
        Economy economy = economy();
        return economy == null || isSeparated(economy) ? null : Double.toString(economy.getBalance(player));
    }

    @Override
    public void load(Player player, String data) {
        Economy economy = economy();
        if (economy == null) {
            if (data == null)
                return;
            throw new IllegalStateException("Solde à restaurer mais aucune économie Vault n'est chargée");
        }
        if (isSeparated(economy))
            return;
        double wanted = data == null ? startingBalance : Double.parseDouble(data);
        double difference = wanted - economy.getBalance(player);
        if (difference == 0)
            return;
        EconomyResponse response = difference > 0
                ? economy.depositPlayer(player, difference)
                : economy.withdrawPlayer(player, -difference);
        if (!response.transactionSuccess() || Math.abs(economy.getBalance(player) - wanted) > 0.01)
            throw new IllegalStateException("L'économie a refusé le solde " + wanted + " : " + response.errorMessage);
    }

    /** Échanger ce solde en plus écraserait celui de l'ancien profil. */
    private boolean isSeparated(Economy economy) {
        return ecoSeparated && economy.getName().startsWith("EcoBits ");
    }

    private static Economy economy() {
        RegisteredServiceProvider<Economy> provider = Bukkit.getServicesManager().getRegistration(Economy.class);
        return provider == null ? null : provider.getProvider();
    }
}
