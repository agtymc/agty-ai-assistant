package org.agty.aiassistant.ui;

import javax.swing.text.*;
import javax.swing.text.html.*;

/** Allow even long identifiers to wrap to the available chat width. */
final class WrappingHtmlKit extends HTMLEditorKit {
    private final ViewFactory factory = new HTMLFactory() {
        @Override public View create(Element element) {
            if (element.getName().equals("div") && "replybubble".equals(element.getAttributes().getAttribute(HTML.Attribute.CLASS)))
                return new ReplyBubbleView(element);
            View view = super.create(element);
            if (view.getClass() == InlineView.class) return new InlineView(element) {
                @Override public float getMinimumSpan(int axis) {
                    return axis == View.X_AXIS ? 0 : super.getMinimumSpan(axis);
                }
            };
            return view;
        }
    };
    // Size short replies to their content and keep them aligned to the left.
    private static final class ReplyBubbleView extends BlockView {
        ReplyBubbleView(Element element) { super(element, View.Y_AXIS); }
        @Override public float getMaximumSpan(int axis) {
            return axis == View.X_AXIS ? getPreferredSpan(axis) : super.getMaximumSpan(axis);
        }
        @Override public float getAlignment(int axis) {
            return axis == View.X_AXIS ? 0f : super.getAlignment(axis);
        }
    }

    @Override public ViewFactory getViewFactory() { return factory; }
}
