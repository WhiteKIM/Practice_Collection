@ApplicationModule(allowedDependencies = {"common::event", "member::exception", "member::api", "item::api", "item::exception", "item::response","common::utils", "outbox::api", "outbox::request", "outbox::response"})
package whitekim.practice.order;

import org.springframework.modulith.ApplicationModule;