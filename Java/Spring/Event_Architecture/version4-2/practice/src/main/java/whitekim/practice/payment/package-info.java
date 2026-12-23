@ApplicationModule(allowedDependencies = {"common::config", "common::event", "common::utils", "outbox::api", "outbox::request", "outbox::response", "order::api"})
package whitekim.practice.payment;

import org.springframework.modulith.ApplicationModule;