package mx.unison.assistant.model;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class PeriodoTest {

    @Test
    void testPeriodoDeUnaFecha() {
        assertEquals("2026-1", Periodo.of(LocalDate.of(2026, 1, 1)));
        assertEquals("2026-1", Periodo.of(LocalDate.of(2026, 7, 31)));
        assertEquals("2026-2", Periodo.of(LocalDate.of(2026, 8, 1)));
        assertEquals("2026-2", Periodo.of(LocalDate.of(2026, 12, 31)));
    }

    @Test
    void testFormatoYAnio() {
        assertTrue(Periodo.isValid("2026-1"));
        assertFalse(Periodo.isValid("2026-3"));
        assertFalse(Periodo.isValid("26-1"));
        assertFalse(Periodo.isValid(null));
        assertEquals(2026, Periodo.yearOf("2026-2"));
        assertEquals(List.of("2026-1", "2026-2"), Periodo.periodsOf(2026));
    }

    @Test
    void testInicioYFinDeCadaPeriodo() {
        assertEquals(LocalDate.of(2026, 1, 1), Periodo.startOf("2026-1"));
        assertEquals(LocalDate.of(2026, 7, 31), Periodo.endOf("2026-1"));
        assertEquals(LocalDate.of(2026, 8, 1), Periodo.startOf("2026-2"));
        assertEquals(LocalDate.of(2026, 12, 31), Periodo.endOf("2026-2"));
    }

    @Test
    void testPeriodoInvalidoLanzaExcepcion() {
        for (String invalido : List.of("", "2026-3", "26-1", "abcd-1")) {
            assertThrows(IllegalArgumentException.class, () -> Periodo.yearOf(invalido));
            assertThrows(IllegalArgumentException.class, () -> Periodo.startOf(invalido));
            assertThrows(IllegalArgumentException.class, () -> Periodo.endOf(invalido));
            assertThrows(IllegalArgumentException.class, () -> Periodo.previous(invalido));
        }
        assertThrows(IllegalArgumentException.class, () -> Periodo.yearOf(null));
        assertThrows(IllegalArgumentException.class, () -> Periodo.startOf(null));
        assertThrows(IllegalArgumentException.class, () -> Periodo.endOf(null));
    }

    @Test
    void testPeriodoAnterior() {
        assertEquals("2026-1", Periodo.previous("2026-2"));
        assertEquals("2025-2", Periodo.previous("2026-1"));
    }

    @Test
    void testVentanasDeRecordatorios() {
        comprobarVentana(Periodo::isPeriodStart, "2026-01-01", "2026-01-20");
        comprobarVentana(Periodo::isPeriodStart, "2026-08-01", "2026-08-20");
        comprobarVentana(Periodo::isMidPeriod, "2026-04-01", "2026-04-15");
        comprobarVentana(Periodo::isMidPeriod, "2026-10-01", "2026-10-15");
        comprobarVentana(Periodo::isPeriodEnd, "2026-07-01", "2026-07-31");
        comprobarVentana(Periodo::isPeriodEnd, "2026-11-25", "2026-12-20");
    }

    @Test
    void testLasVentanasNoSeTraslapan() {
        LocalDate fecha = LocalDate.of(2026, 1, 1);
        while (fecha.getYear() == 2026) {
            int ventanasActivas = 0;
            if (Periodo.isPeriodStart(fecha)) {
                ventanasActivas++;
            }
            if (Periodo.isMidPeriod(fecha)) {
                ventanasActivas++;
            }
            if (Periodo.isPeriodEnd(fecha)) {
                ventanasActivas++;
            }
            assertTrue(ventanasActivas <= 1, "Ventanas traslapadas el " + fecha);
            fecha = fecha.plusDays(1);
        }
        // El cierre del primer periodo termina justo antes del inicio del segundo
        assertTrue(Periodo.isPeriodEnd(LocalDate.of(2026, 7, 31)));
        assertTrue(Periodo.isPeriodStart(LocalDate.of(2026, 8, 1)));
    }

    private void comprobarVentana(Predicate<LocalDate> estaEnVentana, String inicioTexto, String finTexto) {
        LocalDate fechaInicio = LocalDate.parse(inicioTexto);
        LocalDate fechaFin = LocalDate.parse(finTexto);
        assertFalse(estaEnVentana.test(fechaInicio.minusDays(1)));
        assertTrue(estaEnVentana.test(fechaInicio));
        assertTrue(estaEnVentana.test(fechaFin));
        assertFalse(estaEnVentana.test(fechaFin.plusDays(1)));
    }

    @Test
    void testPeriodosRecientes() {
        int anio = LocalDate.now().getYear();
        assertEquals(List.of(anio, anio - 1, anio - 2), Periodo.recentYears());
        assertEquals(6, Periodo.recentPeriods().size());
        assertEquals(anio + "-1", Periodo.recentPeriods().get(0));
    }
}
