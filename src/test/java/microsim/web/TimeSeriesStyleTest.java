/* (C) Copyright 2026, by Ross Richardson
 * Check time-axis and series styling metadata for full and incremental chart responses.
 * @author ross richardson
 */
package microsim.web;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.BasicStroke;
import java.awt.Color;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import microsim.gui.plot.TimeSeriesSimulationPlotter;
import org.jfree.chart.ChartPanel;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.data.xy.XYSeriesCollection;
import org.junit.jupiter.api.Test;

class TimeSeriesStyleTest {
    @SuppressWarnings("unchecked")
    private static Map<String, Object> series(Map<String, Object> chart, int index) {
        return ((List<Map<String, Object>>) chart.get("series")).get(index);
    }

    private static Map<String, Object> read(TimeSeriesSimulationPlotter frame, int since) {
        try {
            return new ChartProcessors.TimeSeriesProcessor().process(frame, since);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    @Test
    void usesExplicitStrokesAndMarkersRegardlessOfTheLabels() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var frame = new TimeSeriesSimulationPlotter("Example", "Value");
            frame.addSource("Simulation", () -> 1, Color.BLUE, true);
            frame.addSource("Validation", () -> 2, Color.BLUE, false);
            frame.addSource("Projection", () -> 3);
            var plot = ((ChartPanel) frame.getContentPane()).getChart().getXYPlot();
            var dataset = (XYSeriesCollection) plot.getDataset();
            for (int i = 0; i < 3; i++) {
                dataset.getSeries(i).add(2021, i);
                dataset.getSeries(i).add(2022, i + 1);
            }
            for (int since : new int[] {0, 1, 2}) {
                var response = read(frame, since);
                assertFalse(response.containsKey("integerXTicks"));
                assertEquals(2, response.get("nextIndex"));
                assertEquals(2 - since, ((List<?>) series(response, 0).get("x")).size());
                var dashed = (Map<?, ?>) series(response, 0).get("style");
                assertArrayEquals(new float[]{10}, (float[]) dashed.get("dash"));
                assertEquals("square", dashed.get("marker"));
                assertEquals(false, dashed.get("filled"));
                assertEquals("#0000ff", dashed.get("color"));
                var solid = (Map<?, ?>) series(response, 1).get("style");
                assertEquals(Map.of("color", "#0000ff", "marker", "circle", "filled", true), solid);
                assertFalse(series(response, 2).containsKey("style"));
            }
            frame.getRenderer().setSeriesShapesVisible(0, false);
            frame.getRenderer().setSeriesStroke(0, new BasicStroke(1f, 0, 0, 10f, new float[]{4f, 2f}, 0f));
            var custom = (Map<?, ?>) series(read(frame, 0), 0).get("style");
            assertFalse(custom.containsKey("marker"));
            assertArrayEquals(new float[]{4f, 2f}, (float[]) custom.get("dash"));
        });
    }

    @Test
    void honoursOnlyAnOptedInTimeAxisWithoutRoundingObservations() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var frame = new TimeSeriesSimulationPlotter("Any title", "Year");
            frame.addSource("A", () -> 1);
            var plot = ((ChartPanel) frame.getContentPane()).getChart().getXYPlot();
            ((XYSeriesCollection) plot.getDataset()).getSeries(0).add(0.25, 12);
            plot.getRangeAxis().setStandardTickUnits(NumberAxis.createIntegerTickUnits());
            assertFalse(read(frame, 0).containsKey("integerXTicks"));
            var axis = (NumberAxis) plot.getDomainAxis();
            axis.setStandardTickUnits(NumberAxis.createIntegerTickUnits());
            axis.getStandardTickUnits().getCeilingTickUnit(40);
            var integer = read(frame, 0);
            assertEquals(true, integer.get("integerXTicks"));
            assertEquals(List.of(0.25), series(integer, 0).get("x"));
            axis.setStandardTickUnits(NumberAxis.createStandardTickUnits());
            assertFalse(read(frame, 0).containsKey("integerXTicks"));
        });
    }
}
