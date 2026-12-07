package org.geysermc.cumulus.form;

import org.geysermc.cumulus.form.util.FormBuilder;
import org.geysermc.cumulus.response.SimpleFormResponse;

/** Compile-only stand-in (see src/floodgateStubs/README.md). */
public interface SimpleForm extends Form {
    static Builder builder() {
        throw new UnsupportedOperationException("stub");
    }

    interface Builder extends FormBuilder<Builder, SimpleForm, SimpleFormResponse> {
        Builder content(String content);

        Builder button(String text);
    }
}
