package mx.unison.assistant.ui.common;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import mx.unison.assistant.model.Opcion;
import org.junit.jupiter.api.Test;

class UiTest {

    @Test
    void testTypeInfoTextAgregaOpcionesAlFinal() {
        Opcion firstOption = buildOption("Coordinador", 80.0);
        Opcion secondOption = buildOption("Colaborador", 50.0);

        String text = Ui.typeInfoText(
            "Elaboración de plan.",
            "Constancia oficial.",
            List.of(firstOption, secondOption)
        );

        assertEquals(
            "Elaboración de plan.\n\nAcreditación:\nConstancia oficial.\n\nOpciones / Criterios:\n- Coordinador (80 pts)\n- Colaborador (50 pts)",
            text
        );
    }

    @Test
    void testTypeInfoTextSinOpcionesConservaFormatoBase() {
        assertEquals(
            "Definición base.\n\nAcreditación:\nConstancia.",
            Ui.typeInfoText("Definición base.", "Constancia.", List.of())
        );
        assertEquals(
            "Definición base.",
            Ui.typeInfoText("Definición base.", null, null)
        );
    }

    @Test
    void testTypeInfoTextConSoloOpcionesNoMuestraMensajeVacio() {
        Opcion onlyOption = buildOption("Participante", 25.0);

        assertEquals(
            "Opciones / Criterios:\n- Participante (25 pts)",
            Ui.typeInfoText(" ", null, List.of(onlyOption))
        );
        assertEquals(
            "Sin información de definición o acreditación para este tipo de actividad.",
            Ui.typeInfoText(null, "", List.of())
        );
    }

    private static Opcion buildOption(String name, double score) {
        Opcion option = new Opcion();
        option.setNombreOpcion(name);
        option.setPuntajeOpcion(score);
        return option;
    }
}
