// Colors the highlighted quotes in the text, and describes the selected text as a quote.
// The colors need WebView 105. Before that the quotes are only in the list.

(function () {
    if (window.__tsundokuQuotes) return;

    // The two reading modes differ in spaces, line breaks and pictures, so only other characters
    // count. Same in QuoteHighlights.kt.
    var HIDDEN = /[\s\uFFFC]/g;
    var drawn = [];

    function visible(text) {
        return text.replace(HIDDEN, '');
    }

    // The visible text of a chapter, and the number of the character each text node starts with.
    function read(chapter) {
        var walker = document.createTreeWalker(chapter, NodeFilter.SHOW_TEXT);
        var nodes = [];
        var text = '';
        while (walker.nextNode()) {
            var node = walker.currentNode;
            if (node.parentNode.closest('script, style')) continue;
            nodes.push({ node: node, from: text.length });
            text += visible(node.data);
        }
        return { nodes: nodes, text: text };
    }

    // Where visible character number `index` is.
    function locate(nodes, index) {
        var i = nodes.length - 1;
        while (nodes[i].from > index) i--;
        var data = nodes[i].node.data;
        var left = index - nodes[i].from;
        for (var offset = 0; ; offset++) {
            if (visible(data[offset]) && left-- === 0) return { node: nodes[i].node, offset: offset };
        }
    }

    function countBefore(nodes, range) {
        for (var i = 0; i < nodes.length; i++) {
            var node = nodes[i].node;
            if (node === range.startContainer) {
                return nodes[i].from + visible(node.data.slice(0, range.startOffset)).length;
            }
            if (range.comparePoint(node, 0) >= 0) return nodes[i].from;
        }
        return null;
    }

    function paragraphIndex(chapter, range) {
        var plain = chapter.querySelector('[data-tsundoku-plain-text]');
        if (plain) {
            var before = document.createRange();
            before.selectNodeContents(plain);
            before.setEnd(range.startContainer, range.startOffset);
            return before.toString().split('\n').slice(0, -1).filter(function (line) { return line.trim(); }).length;
        }
        var blocks = chapter.querySelectorAll('p, li, blockquote, h1, h2, h3, h4, h5, h6, pre');
        for (var i = 0; i < blocks.length; i++) {
            if (blocks[i].contains(range.startContainer)) return i;
        }
        return null;
    }

    function show(quotes) {
        if (!window.CSS || !CSS.highlights) return;
        drawn = [];
        document.querySelectorAll('tsundoku-chapter').forEach(function (chapter) {
            var wanted = quotes.filter(function (quote) {
                return quote.chapterName === chapter.dataset.chapterTitle && visible(quote.marked || quote.content);
            });
            if (!wanted.length) return;
            var content = read(chapter);
            wanted.forEach(function (quote) {
                var text = visible(quote.marked || quote.content);
                var best = -1;
                for (var at = content.text.indexOf(text); at >= 0; at = content.text.indexOf(text, at + 1)) {
                    if (best < 0 || Math.abs(at - quote.start) < Math.abs(best - quote.start)) best = at;
                }
                if (best < 0) return;
                var first = locate(content.nodes, best);
                var last = locate(content.nodes, best + text.length - 1);
                var range = document.createRange();
                range.setStart(first.node, first.offset);
                range.setEnd(last.node, last.offset + 1);
                drawn.push({ id: quote.id, chapter: chapter, start: best, end: best + text.length, range: range });
            });
        });
        CSS.highlights.set('tsundoku-quotes', new Highlight(...drawn.map(function (quote) { return quote.range; })));
    }

    // The selected text as a quote, with the ids of the highlights it touches. Ends the selection.
    function takeSelection() {
        var selection = window.getSelection();
        var text = selection ? selection.toString().trim() : '';
        if (!text) return null;
        var range = selection.getRangeAt(0);
        var node = range.startContainer;
        var chapter = (node.closest ? node : node.parentNode).closest('tsundoku-chapter');
        if (!chapter) return null;
        var start = countBefore(read(chapter).nodes, range);
        var end = start + visible(text).length;
        var quote = {
            chapterName: chapter.dataset.chapterTitle,
            content: text,
            paragraphIndex: paragraphIndex(chapter, range),
            start: start,
        };
        var touched = drawn.filter(function (other) {
            return other.chapter === chapter && other.start < end && start < other.end;
        });
        selection.removeAllRanges();
        return { quote: quote, touched: touched.map(function (other) { return other.id; }) };
    }

    window.__tsundokuQuotes = { show: show, takeSelection: takeSelection };
})();
