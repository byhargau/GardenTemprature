package com.garden.thermal.config;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.garden.thermal.reading.ReadingService;
import com.garden.thermal.reading.dto.ReadingRequest;
import com.garden.thermal.user.User;
import com.garden.thermal.user.UserRepository;
import com.garden.thermal.zone.Zone;
import com.garden.thermal.zone.ZoneRepository;

@Configuration
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
public class DataSeeder {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    // Demo login the seeded data belongs to: username "demo" / password "demo12345".
    private static final String DEMO_USERNAME = "demo";
    private static final String DEMO_EMAIL = "demo@example.com";
    private static final String DEMO_PASSWORD = "demo12345";
    // Fixed device key so the sensor simulator works against the demo account
    // out of the box (real users get a random key at registration).
    private static final String DEMO_API_KEY = "gt_demo_device_key";

    private static final String[][] SAMPLE_ZONES = {
        {"Tomato Bed North", "Raised bed, full sun", "raised-bed"},
        {"Herb Spiral",      "Partial shade",        "spiral"},
        {"Greenhouse A",     "Climate controlled",   "greenhouse"},
        {"Open Field West",  "Exposed, windy",       "open-field"},
    };

    @Bean
    ApplicationRunner seed(UserRepository userRepo, ZoneRepository zones,
            ReadingService readings, PasswordEncoder passwordEncoder) {
        return args -> {
            // 1) Ensure the demo user exists (owner of all demo data).
            User demo = userRepo.findByUsername(DEMO_USERNAME).orElseGet(() -> {
                User u = new User();
                u.setUsername(DEMO_USERNAME);
                u.setEmail(DEMO_EMAIL);
                u.setFullName("Demo Gardener");
                u.setPasswordHash(passwordEncoder.encode(DEMO_PASSWORD));
                u.setApiKey(DEMO_API_KEY);
                User saved = userRepo.save(u);
                log.info("Seeded demo user '{}' (password '{}', apiKey '{}').",
                        DEMO_USERNAME, DEMO_PASSWORD, DEMO_API_KEY);
                return saved;
            });
            // Ensure the demo user always has the fixed key (e.g. pre-existing data).
            if (!DEMO_API_KEY.equals(demo.getApiKey())) {
                demo.setApiKey(DEMO_API_KEY);
                userRepo.save(demo);
            }

            // 2) Claim any pre-existing zones that have no owner (from older data)
            //    so they remain visible after per-user isolation was introduced.
            List<Zone> orphans = zones.findByOwnerIdIsNull();
            if (!orphans.isEmpty()) {
                orphans.forEach(z -> z.setOwnerId(demo.getId()));
                zones.saveAll(orphans);
                log.info("Assigned {} unowned zone(s) to demo user.", orphans.size());
            }

            // 3) If there are no zones at all, seed demo zones + readings.
            if (zones.count() == 0) {
                List<Zone> created = new ArrayList<>();
                for (String[] z : SAMPLE_ZONES) {
                    Zone zone = new Zone();
                    zone.setName(z[0]);
                    zone.setDescription(z[1]);
                    zone.setSurfaceType(z[2]);
                    zone.setOwnerId(demo.getId());
                    created.add(zones.save(zone));
                }
                log.info("Seeded {} demo zones.", created.size());
                seedReadings(readings, created);
            } else {
                log.info("Seed skipped: zones already present.");
            }
        };
    }

    /** ~14 days of hourly readings per zone so dashboards render immediately. */
    private void seedReadings(ReadingService readings, List<Zone> zones) {
        Instant start = Instant.now().minus(14, ChronoUnit.DAYS);
        Instant now = Instant.now();
        List<ReadingRequest> batch = new ArrayList<>();
        var rnd = ThreadLocalRandom.current();
        for (Zone zone : zones) {
            double base = 8 + rnd.nextDouble(18); // per-zone baseline
            for (Instant t = start; t.isBefore(now); t = t.plus(1, ChronoUnit.HOURS)) {
                double hour = (t.getEpochSecond() / 3600.0) % 24;
                double diurnal = 9 * Math.sin((hour - 9) / 24 * 2 * Math.PI);
                double temp = base + diurnal + rnd.nextGaussian() * 1.5;
                batch.add(new ReadingRequest(zone.getId(), "sim-" + zone.getId(),
                        Math.round(temp * 10.0) / 10.0, t));
            }
        }
        readings.ingestBatch(batch);
        log.info("Seeded {} simulated sensor readings.", batch.size());
    }
}
