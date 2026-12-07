package org.geysermc.cumulus.form.util;

import java.util.function.Consumer;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.response.FormResponse;

/** Compile-only stand-in (see src/floodgateStubs/README.md). */
public interface FormBuilder<B extends FormBuilder<B, F, R>, F extends Form, R extends FormResponse> {
    B title(String title);

    B validResultHandler(Consumer<R> handler);

    F build();
}
