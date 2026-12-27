package com.meterlatch.examples.docapi;

/** The product DocAPI sells. */
public record TextAnalysis(long words, long characters, long lines) {

    public static TextAnalysis of(String text) {
        return new TextAnalysis(
                text.strip().split("\\s+").length,
                text.codePointCount(0, text.length()),
                text.lines().count()
        );
    }
}
