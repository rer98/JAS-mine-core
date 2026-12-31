/* (C) Copyright 2026, by Ross Richardson
 * Regression checks for automatic and explicit groups in weighted population pyramids.
 * @author ross richardson
 */
package microsim.gui.plot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import javax.swing.SwingUtilities;
import microsim.dev.statistics.WeightedValues;
import org.jfree.chart.ChartPanel;
import org.jfree.data.category.CategoryDataset;
import org.junit.jupiter.api.Test;

class WeightedPyramidPlotterTests {
    private static final WeightedValues<Integer> EMPTY = new WeightedValues<>(List.of(), List.of());

    private static CategoryDataset update(Weighted_PyramidPlotter plot, WeightedValues<Integer> left,
            WeightedValues<Integer> right) {
        plot.setScalingFactor(1.0);
        plot.setLeft(() -> left);
        plot.setRight(() -> right);
        plot.update();
        var panel = (ChartPanel) plot.getContentPane();
        return panel.getChart().getCategoryPlot().getDataset();
    }

    private static void checkRange(CategoryDataset data, int youngest, int oldest) {
        assertEquals(oldest - youngest + 1, data.getColumnCount());
        assertEquals(String.valueOf(oldest), data.getColumnKey(0).toString());
        assertEquals(String.valueOf(youngest), data.getColumnKey(data.getColumnCount() - 1).toString());
    }

    private static void checkTotals(CategoryDataset data, double left, double right) {
        double[] totals = new double[2];
        for (int i = 0; i < data.getColumnCount(); i++) {
            totals[0] += data.getValue(0, i).doubleValue();
            totals[1] += data.getValue(1, i).doubleValue();
        }
        assertEquals(left, totals[0]);
        assertEquals(right, totals[1]);
    }

    @Test
    void includesTheOlderGroupOnEitherSideAndRecomputesTheRange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var plot = new Weighted_PyramidPlotter();
            var younger = new WeightedValues<>(List.of(20, 30), List.of(1.0, 3.0));
            var older = new WeightedValues<>(List.of(25, 35), List.of(2.0, 4.0));

            var rightOlder = update(plot, younger, older);
            checkRange(rightOlder, 20, 35);
            assertEquals(4.0, rightOlder.getValue(1, 0).doubleValue());
            checkTotals(rightOlder, -4.0, 6.0);

            var leftOlder = update(plot, older, younger);
            checkRange(leftOlder, 20, 35);
            assertEquals(-4.0, leftOlder.getValue(0, 0).doubleValue());
            checkTotals(leftOlder, -6.0, 4.0);

            var equal = update(plot, younger, younger);
            checkRange(equal, 20, 30);
            checkTotals(equal, -4.0, 4.0);
        });
    }

    @Test
    void anEmptySideDoesNotSetTheRangeOrCapAgesAtOneHundred() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var plot = new Weighted_PyramidPlotter();
            var ages = new WeightedValues<>(List.of(97, 103), List.of(1.5, 2.0));
            var leftOnly = update(plot, ages, EMPTY);
            checkRange(leftOnly, 97, 103);
            checkTotals(leftOnly, -3.5, 0);
            var rightOnly = update(plot, EMPTY, ages);
            checkRange(rightOnly, 97, 103);
            checkTotals(rightOnly, 0, 3.5);
        });
    }

    @Test
    void preservesTheEmptyPopulationDefault() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var data = update(new Weighted_PyramidPlotter(), EMPTY, EMPTY);
            checkRange(data, 0, 100);
            checkTotals(data, 0, 0);
        });
    }

    @Test
    void respectsExplicitGroupsEvenWhenAnObservationIsOutsideThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var plot = new Weighted_PyramidPlotter(new String[]{"20s", "30s"},
                    new double[][]{{20, 29}, {30, 39}});
            var left = new WeightedValues<>(List.of(25, 45), List.of(2.0, 1.0));
            var right = new WeightedValues<>(List.of(35), List.of(3.0));
            var data = update(plot, left, right);
            assertEquals(2, data.getColumnCount());
            assertEquals("20s", data.getColumnKey(0).toString());
            assertEquals("30s", data.getColumnKey(1).toString());
            checkTotals(data, -2.0, 3.0);
        });
    }
}
