package de.lightrixx.punish.update;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.GeplanteAufgabe;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import static org.mockito.Mockito.*;

class UpdateZeitplanTest {
    @ParameterizedTest
    @CsvSource({"false,0", "true,0", "false,60", "true,60"})
    void startUndIntervallSindUnabhaengig(boolean start, long minuten) {
        var planer = mock(AuftragsPlaner.class);
        var plan = new UpdateZeitplan();
        plan.plane(planer, "Quelle", minuten, start, () -> {});
        if (minuten > 0) {
            verify(planer).intervallAsync(any(), eq(start ? 20L : 72_000L), eq(72_000L));
        } else if (start) {
            verify(planer).spaeterAsync(any(), eq(20L));
        }
        verifyNoMoreInteractions(planer);
    }

    @Test
    void reloadErsetztAlteQuelleUndLaesstGleicheFristBestehen() {
        var planer = mock(AuftragsPlaner.class);
        var aufgabe = mock(GeplanteAufgabe.class);
        var alt = mock(Runnable.class);
        var neu = mock(Runnable.class);
        var plan = new UpdateZeitplan();
        when(planer.intervallAsync(any(), anyLong(), anyLong())).thenReturn(aufgabe);
        plan.plane(planer, "A", 60, true, alt);
        plan.plane(planer, "A", 60, false, alt);
        var lauf = ArgumentCaptor.forClass(Runnable.class);
        verify(planer).intervallAsync(lauf.capture(), eq(20L), eq(72_000L));
        plan.plane(planer, "B", 15, false, neu);
        verify(aufgabe).abbrechen();
        lauf.getValue().run();
        verifyNoInteractions(alt);
        verify(planer).intervallAsync(lauf.capture(), eq(18_000L), eq(18_000L));
        lauf.getValue().run();
        plan.plane(planer, "", 0, true, neu);
        lauf.getValue().run();
        verify(neu).run();
        verify(aufgabe, times(2)).abbrechen();
        plan.schliessen();
        plan.plane(planer, "A", 0, true, neu);
        verify(planer, never()).spaeterAsync(any(), anyLong());
    }
}
