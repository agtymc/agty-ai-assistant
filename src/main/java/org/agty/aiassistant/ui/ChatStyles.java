package org.agty.aiassistant.ui;

import org.agty.aiassistant.settings.ChatAppearance;
import javax.swing.*;
import java.awt.*;

final class ChatStyles {
    static String css(ChatAppearance.Data d, boolean browser) {
        Color background = UIManager.getColor("EditorPane.background");
        Color foreground = UIManager.getColor("EditorPane.foreground");
        if (background == null) background = Color.WHITE;
        if (foreground == null) foreground = Color.BLACK;
        boolean dark = background.getRed() + background.getGreen() + background.getBlue() < 384;
        String bg = d.ideColors ? CodeHighlighting.hex(background) : color(d.background, "#1e1f22");
        String fg = d.ideColors ? CodeHighlighting.hex(foreground) : color(d.foreground, "#dfe1e5");
        String user = d.ideColors ? dark ? "#34363c" : "#e9edf5" : color(d.userBackground, "#34363c");
        String accent = d.ideColors ? dark ? "#8cb4ff" : "#245fc4" : color(d.accent, "#8cb4ff");
        String replyBackground = CodeHighlighting.hex(com.intellij.ui.ColorUtil.mix(Color.decode(bg), Color.decode(accent), 0.20));
        String codeBg = CodeHighlighting.hex(com.intellij.openapi.editor.colors.EditorColorsManager.getInstance().getGlobalScheme().getDefaultBackground());
        int textSize = ChatTypography.size(d.fontSize), activitySize = ChatTypography.size(d.activitySize), codeSize = ChatTypography.size(d.codeSize);
        // Swing StyleSheet needs whitespace after commas between selectors.
        String css = "body{font-family:'" + family(d.font) + "',sans-serif;font-size:" + textSize + "px;background:" + bg + ";color:" + fg + ";margin:0;padding:18px;}"
                + "a{color:" + accent + ";text-decoration:none;}p{margin:8px 0;} .card, .user, .assistant, .notice, .activity{margin-bottom:" + d.spacing + "px;padding:8px 0;}"
                + ".user{background:" + user + ";padding:12px;margin-left:56px;} .title{font-weight:bold;margin-bottom:8px;}"
                + ".assistant{margin-right:44px;padding:0;} .replybubble{background-color:" + replyBackground + ";padding:12px 14px;}"
                + ".assistant .title{color:" + accent + ";}"
                + "ul, ol{margin-top:8px;margin-bottom:8px;}li{margin-bottom:3px;}li p{margin:0 0 4px;}"
                + "li ul, li ol{margin-top:4px;margin-bottom:0;}"
                + ".usertext{white-space:pre-wrap;tab-size:4;overflow-wrap:anywhere;}"
                + ".activity{padding:8px;border-left:2px solid " + accent + ";font-size:" + activitySize + "px;} .activity p{font-size:" + activitySize + "px;}"
                + "code{font-family:'" + family(d.codeFont) + "',monospace;font-size:" + codeSize + "px;}"
                + ".codehead{font-size:" + ChatTypography.size(12) + "px;padding:9px 12px;background:" + codeBg + ";color:" + accent + ";margin-top:12px;}"
                + ".codehead a{float:right;} .codeblock{padding:12px;background:" + codeBg + ";font-size:" + codeSize + "px;}"
                + "td, th{padding:6px;border:1px solid #777777;}blockquote{margin-left:0;padding-left:12px;border-left:2px solid " + accent + ";}"
                + ".copy{font-size:" + ChatTypography.size(11) + "px;font-weight:normal;} .welcome{text-align:center;padding:40px 10px;}";
        css += ".diff{border-collapse:collapse;width:100%;}.diff td{border:0;padding:1px 4px;vertical-align:top;}"
                + ".diff .gutter{width:32px;text-align:right;color:" + (dark ? "#aaaaaa" : "#666666") + ";}"
                + ".diff .addition{background:" + (dark ? "#24412c" : "#e2f4e5") + ";}.diff .deletion{background:"
                + (dark ? "#4b2929" : "#fbe3e3") + ";}";
        if (browser) css += "*{box-sizing:border-box;}body{line-height:1.55;overflow-wrap:anywhere;}#chat{max-width:1100px;margin:auto;}"
                + ".card{width:100%;} .user{width:fit-content;max-width:calc(85% - 20px);margin-left:auto;border-radius:12px;padding:10px 14px;}"
                + ".assistant{width:fit-content;max-width:calc(94% - 20px);margin-right:auto;}"
                + ".activity{border-radius:6px;opacity:.85;} .title{display:flex;gap:12px;align-items:center;font-size:" + activitySize + "px;} .title .copy{margin-left:auto;opacity:.65;}"
                + ".codehead{border:1px solid #7775;border-bottom:0;border-radius:9px 9px 0 0;}"
                + ".codeblock{border:1px solid #7775;border-top:0;border-radius:0 0 9px 9px;overflow-x:auto;line-height:1.55;}"
                + ".codeblock code{white-space:" + (d.wrapCode ? "pre-wrap;overflow-wrap:anywhere;" : "pre;overflow-wrap:normal;") + "}"
                + "ul, ol{padding-inline-start:1.75em;}table{border-collapse:collapse;max-width:100%;}h1,h2,h3{line-height:1.3;}::-webkit-scrollbar{width:8px;height:8px;}::-webkit-scrollbar-thumb{background:#8885;border-radius:8px;}";
        return css;
    }
    private static String family(String value) { return value.replaceAll("[^\\p{L}\\p{N} _-]", ""); }
    private static String color(String value, String fallback) { return value.matches("#[0-9a-fA-F]{6}") ? value : fallback; }
}
