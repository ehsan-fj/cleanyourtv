package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * The weather pill's detail line: today's range, the chance of rain and the age of the reading,
 * all out of the cache the pill already holds. Pinned here because a missing field must drop out
 * quietly rather than leave a dangling separator on the TV.
 */
public class WeatherDetailTest {

    @Test
    public void fullReadingIsTwoTidyLines() {
        assertEquals("Wellington: 14°C, Partly cloudy\nHigh 17° · Low 9° · rain 30% · updated 12 min ago",
                WeatherManager.detailText("Wellington", "14", "Partly cloudy", "17", "9", "30", 12));
    }

    @Test
    public void missingRainAndRangeDropOut() {
        assertEquals("14°C, Sunny\nupdated just now",
                WeatherManager.detailText("", "14", "Sunny", "", "", "", 0));
    }

    @Test
    public void ageUsesMinutesThenHours() {
        assertEquals("14°C\nupdated 1 min ago", WeatherManager.detailText("", "14", "", "", "", "", 1));
        assertEquals("14°C\nupdated 2 h ago", WeatherManager.detailText("", "14", "", "", "", "", 121));
    }

    @Test
    public void aLocationWithNoReadingKeepsItsColon() {
        assertEquals("Wellington: Partly cloudy", WeatherManager.detailText("Wellington", "", "Partly cloudy", "", "", "", -1));
    }

    @Test
    public void anEmptyCacheProducesNothing() {
        assertEquals("", WeatherManager.detailText("", "", "", "", "", "", -1));
    }
}
