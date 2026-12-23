package com.dreamspace.user.weather;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.LoggerFactory;

/** Weather is optional. Load the bundled GeoNames snapshot only on the first request. */
final class CityIndex {
  record City(int id, int latitudeE2, int longitudeE2) {}

  private static final Map<Integer, City> CITIES = load();

  static City find(int id) { return CITIES.get(id); }

  private static Map<Integer, City> load() {
    Map<Integer, City> cities = new HashMap<>();
    try (var stream = CityIndex.class.getResourceAsStream("/weather/cities.json")) {
      var rows = new ObjectMapper().readTree(stream).required("cities");
      for (var row : rows) {
        int id = row.required(0).intValue();
        int lat = row.required(1).intValue();
        int lon = row.required(2).intValue();
        if (id < 1 || lat < -9000 || lat > 9000 || lon < -18000 || lon > 18000
            || cities.put(id, new City(id, lat, lon)) != null) {
          throw new IOException("Invalid GeoNames city");
        }
      }
      if (cities.isEmpty()) throw new IOException("Empty GeoNames snapshot");
      return cities;
    } catch (IOException | RuntimeException failure) {
      LoggerFactory.getLogger(CityIndex.class).warn("Weather disabled: unreadable city index");
      return Map.of();
    }
  }

  private CityIndex() {}
}
