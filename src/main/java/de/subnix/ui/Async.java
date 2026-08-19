package de.subnix.ui;

import com.vaadin.flow.component.UI;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.eclipse.microprofile.context.ManagedExecutor;

/**
 * Runs a (possibly slow, cluster-network-bound) call off the Vaadin
 * session/event-loop thread, then applies its result back to the UI via
 * {@code UI.access(...)}. Exists specifically so poll listeners never
 * repeat the predecessor's bug: calling a blocking backend/cluster call
 * directly inside {@code ui.addPollListener(...)} holds the Vaadin
 * session lock for the whole call duration, which on a large cluster
 * produced real Vert.x BlockedThreadChecker warnings (the motivation for
 * this whole port, see PLAN.md's Context section) -- every poll-driven
 * view (ResourceListView, EventsView, HelmReleasesView,
 * ResourceDetailDialog) must route its backend call through this helper,
 * never call it inline in the listener body.
 */
@ApplicationScoped
public class Async
{
    @Inject
    ManagedExecutor executor;

    public <T> void run(UI ui, Supplier<T> work, Consumer<T> onSuccess, Consumer<Throwable> onError)
    {
        executor.runAsync(() -> {
            try
            {
                T result = work.get();
                ui.access(() -> onSuccess.accept(result));
            }
            catch (Throwable t)
            {
                ui.access(() -> onError.accept(t));
            }
        });
    }
}
