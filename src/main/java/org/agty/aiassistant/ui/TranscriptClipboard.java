package org.agty.aiassistant.ui;

/** Undo presentation whitespace without changing meaningful Unicode or line breaks. */
final class TranscriptClipboard {
    static String plainText(String text) {
        return text == null ? null : text.replace('\u00a0', ' ');
    }

    static String selectedText(javax.swing.JEditorPane pane) {
        int start = pane.getSelectionStart(), end = pane.getSelectionEnd();
        if (start == end) return null;
        if (!(pane.getDocument() instanceof javax.swing.text.html.HTMLDocument doc))
            try { return plainText(pane.getDocument().getText(start, end - start)); }
            catch (javax.swing.text.BadLocationException e) { throw new IllegalStateException(e); }
        var result = new StringBuilder();
        try {
            for (int offset = start; offset < end;) {
                var element = doc.getCharacterElement(offset);
                var attributes = element.getAttributes();
                int limit = Math.min(end, element.getEndOffset());
                Object span = attributes.getAttribute(javax.swing.text.html.HTML.Tag.SPAN);
                boolean tab = span instanceof javax.swing.text.AttributeSet set
                        && "agty-tab".equals(set.getAttribute(javax.swing.text.html.HTML.Attribute.CLASS));
                if (attributes.getAttribute(javax.swing.text.StyleConstants.NameAttribute) == javax.swing.text.html.HTML.Tag.BR)
                    result.append('\n');
                else if (tab && offset == element.getStartOffset() && limit == element.getEndOffset())
                    result.append('\t');
                else result.append(plainText(doc.getText(offset, limit - offset)));
                offset = limit;
            }
        } catch (javax.swing.text.BadLocationException e) { throw new IllegalStateException(e); }
        return result.toString();
    }

    static String browserScript() {
        return "document.addEventListener('copy',e=>{const s=getSelection();"
                + "if(!s||s.isCollapsed||!e.clipboardData)return;"
                + "e.clipboardData.setData('text/plain',s.toString().replace(/\\u00a0/g,' '));e.preventDefault();});";
    }
}
