# Search inside files: keys read as bytes (#1237)

The Search tab looks for words in every indexed PDF. Each document has a key file with its folded text, which tells whether the document needs reading at all. `LibraryIndex` used to turn every key into a string first. It now compares the bytes, 64 KB at a time, with Horspool's search. In UTF-8 equal bytes are equal letters, so the results are the same.

Measured on a cloud computer (JVM unit test, 150 documents of 200 pages with mixed Arabic and Latin words, 207 MB of index, files already in the system's cache, four runs of each):

| Search | Before | After |
| --- | --- | --- |
| a word in no document | 447-470 ms | 159-170 ms |
| a rare word, 9 hits | 609-616 ms | 229-267 ms |
| a word in some documents, 58 hits | 1264-1300 ms | 881-889 ms |
| a common word, the 200 hits limit | 891-988 ms | 735-762 ms |

What is left for the last two is reading the text of the documents that have the words, to show the words around each hit. Not measured on a phone: `inside_search` in the diagnostics log has the time.
