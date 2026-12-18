package dev.fleksy.resourcecheck;

import com.syntellia.fleksy.api.FLEditorState;
import com.syntellia.fleksy.api.FleksyListenerInterface;

/** In-memory editor callbacks for engine initialization; no host-app text is accessed. */
final class ProbeListener extends FleksyListenerInterface {
    private final FLEditorState editor = new FLEditorState();
    ProbeListener() { super(null, false); }
    @Override public void onChangeSelection(int start, int end) {
        editor.setSelectionStart(start);
        editor.setSelectionEnd(end);
    }
    @Override public void onCommitText(String text) { editor.setText(editor.getText() + text); }
    @Override public FLEditorState onRequestEditorState() { return editor; }
    @Override public void onSetComposingRegion(int start, int end) {}
    @Override public void onSetComposingText(String text, int cursor) {}
    @Override public void onSetConvertingText(String text, int cursor) {}
    @Override public void onSetInputtingText(String text, int cursor) {}
}
