package ru.practicum.explorewithme.event.mapper;

import lombok.experimental.UtilityClass;
import ru.practicum.explorewithme.event.dto.Location;
import ru.practicum.explorewithme.event.entity.LocationEmbeddable;

@UtilityClass
public class LocationMapper {
    public static Location toLocation(LocationEmbeddable locationEmbeddable) {
        return new Location(locationEmbeddable.getLat(), locationEmbeddable.getLon());
    }

    public static LocationEmbeddable toLocationEmbeddable(Location location) {
        return new LocationEmbeddable(location.lat(), location.lon());
    }
}
