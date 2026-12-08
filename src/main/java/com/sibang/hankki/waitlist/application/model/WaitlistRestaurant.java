package com.sibang.hankki.waitlist.application.model;

import java.util.UUID;

public record WaitlistRestaurant(
        UUID id, String slug, String name, String cuisineType, String citySlug, String cityName, String timezone) {
}
