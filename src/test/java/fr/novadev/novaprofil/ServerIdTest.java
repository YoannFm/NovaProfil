package fr.novadev.novaprofil;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ServerIdTest {

    @Test
    void uneVariableAbsenteNeDonneJamaisUnNomCommun() {
        UnaryOperator<String> variables = Collections.singletonMap("MON_ID", "$7")::get;
        assertEquals("serveur1", NovaProfil.resolve("serveur1", variables));
        assertEquals("island-$7", NovaProfil.resolve("island-${MON_ID}", variables));
        assertEquals("", NovaProfil.resolve("island-${ABSENTE}", variables));
        assertEquals("", NovaProfil.resolve("island-${MON_ID}-${ABSENTE}", variables));
        assertEquals("", NovaProfil.resolve("island-${VIDE}", name -> " "));
    }
}
