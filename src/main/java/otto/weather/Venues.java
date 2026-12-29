package otto.weather;

import java.util.Map;

import otto.nflverse.Schedule;

/**
 * Finds whether weather can reach a game, and where. Roof types are held
 * here because the schedule calls some open-air stadiums abroad domes; its
 * roof column decides only for a roof that opens.
 */
final class Venues {

    private enum Roof { NONE, FIXED, OPENS }

    /** @param spot where it is; null under a fixed roof, where no forecast is needed */
    private record Stadium(Roof roof, Exposure.Outdoors spot, boolean hasHomeTeam) {
    }

    private static final Map<String, Stadium> STADIUMS = Map.ofEntries(
            openAir("BAL00", 39.28, -76.62),
            openAir("BOS00", 42.09, -71.26),
            openAir("BUF00", 42.77, -78.79),
            openAir("CAR00", 35.23, -80.85),
            openAir("CHI98", 41.86, -87.62),
            openAir("CIN00", 39.10, -84.52),
            openAir("CLE00", 41.51, -81.70),
            openAir("DEN00", 39.74, -105.02),
            openAir("GNB00", 44.50, -88.06),
            openAir("JAX00", 30.32, -81.64),
            openAir("KAN00", 39.05, -94.48),
            openAir("MIA00", 25.96, -80.24),
            openAir("NAS00", 36.17, -86.77),
            openAir("NYC01", 40.81, -74.07),
            openAir("PHI00", 39.90, -75.17),
            openAir("PIT00", 40.45, -80.02),
            openAir("SEA00", 47.60, -122.33),
            openAir("SFO01", 37.40, -121.97),
            openAir("TAM00", 27.98, -82.50),
            openAir("WAS00", 38.91, -76.86),
            opens("ATL97", 33.76, -84.40),
            opens("DAL00", 32.75, -97.09),
            opens("HOU00", 29.68, -95.41),
            opens("IND00", 39.76, -86.16),
            opens("PHO00", 33.53, -112.26),
            covered("DET00"),
            covered("LAX01"),
            covered("MIN01"),
            covered("NOR00"),
            covered("VEG00"),
            abroad("GER00", Roof.NONE, 48.22, 11.62),
            abroad("LON00", Roof.NONE, 51.56, -0.28),
            abroad("LON02", Roof.NONE, 51.60, -0.07),
            abroad("MAD01", Roof.OPENS, 40.45, -3.69),
            abroad("MEL00", Roof.NONE, -37.82, 144.98),
            abroad("MEX00", Roof.NONE, 19.30, -99.15),
            abroad("MUN01", Roof.NONE, 48.22, 11.62),
            abroad("PAR00", Roof.NONE, 48.92, 2.36),
            abroad("RIO00", Roof.NONE, -22.91, -43.23),
            abroad("SAO00", Roof.NONE, -23.55, -46.47));

    private Venues() {
    }

    sealed interface Exposure {

        record Outdoors(double latitude, double longitude) implements Exposure {
        }

        record Covered() implements Exposure {
        }

        /** @param reason why Otto can't tell, in words fit to show the user */
        record Unknown(String reason) implements Exposure {
        }
    }

    static Exposure of(Schedule.Game game) {
        Schedule.Venue venue = game.venue();
        Stadium stadium = venue.stadiumId() == null ? null : STADIUMS.get(venue.stadiumId());
        if (stadium == null || (venue.neutral() && stadium.hasHomeTeam())) {
            return new Exposure.Unknown("the schedule doesn't say which stadium it's in");
        }
        return switch (stadium.roof()) {
            case NONE -> stadium.spot();
            case FIXED -> new Exposure.Covered();
            case OPENS -> switch (venue.roof()) {
                case "open" -> stadium.spot();
                case "closed" -> new Exposure.Covered();
                case null, default -> new Exposure.Unknown(
                        "the roof can close and the schedule doesn't say if it will");
            };
        };
    }

    private static Map.Entry<String, Stadium> openAir(String id, double latitude,
            double longitude) {
        return Map.entry(id, new Stadium(Roof.NONE,
                new Exposure.Outdoors(latitude, longitude), true));
    }

    private static Map.Entry<String, Stadium> opens(String id, double latitude,
            double longitude) {
        return Map.entry(id, new Stadium(Roof.OPENS,
                new Exposure.Outdoors(latitude, longitude), true));
    }

    private static Map.Entry<String, Stadium> covered(String id) {
        return Map.entry(id, new Stadium(Roof.FIXED, null, true));
    }

    private static Map.Entry<String, Stadium> abroad(String id, Roof roof, double latitude,
            double longitude) {
        return Map.entry(id, new Stadium(roof, new Exposure.Outdoors(latitude, longitude),
                false));
    }
}
