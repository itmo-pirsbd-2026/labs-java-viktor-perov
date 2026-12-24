# Флеймграфы: горячие методы

### naive, CPU (async-profiler)

Всего сэмплов: 3126.

| Метод (лист стека) | Self, сэмплов | Self, % |
|---|---:|---:|
| `java.lang.Long.compare` | 840 | 26.9 |
| `write` | 391 | 12.5 |
| `org.lab.extmem.PairSorter.sort` | 374 | 12.0 |
| `read` | 117 | 3.7 |
| `java.util.concurrent.locks.AbstractQueuedSynchronizer.compareAndSetState` | 110 | 3.5 |
| `java.util.concurrent.locks.AbstractOwnableSynchronizer.setExclusiveOwnerThread` | 85 | 2.7 |
| `org.lab.extmem.PairSorter.swap` | 81 | 2.6 |
| `org.lab.extmem.RecordOrder.compare` | 77 | 2.5 |
| `java.io.BufferedOutputStream.growIfNeeded` | 74 | 2.4 |
| `java.io.BufferedInputStream.implRead` | 74 | 2.4 |

### optimized, CPU (async-profiler)

Всего сэмплов: 1607.

| Метод (лист стека) | Self, сэмплов | Self, % |
|---|---:|---:|
| `java.lang.Long.compare` | 779 | 48.5 |
| `org.lab.extmem.PairSorter.sort` | 229 | 14.3 |
| `org.lab.extmem.RecordOrder.compare` | 149 | 9.3 |
| `org.lab.extmem.PairSorter.swap` | 144 | 9.0 |
| `write` | 34 | 2.1 |
| `org.lab.extmem.ExternalMergeSorter.siftDown` | 34 | 2.1 |
| `org.lab.extmem.PairSorter.insertionSort` | 30 | 1.9 |
| `java.util.ArrayList.elementData` | 25 | 1.6 |
| `java.util.Objects.checkIndex` | 23 | 1.4 |
| `read` | 21 | 1.3 |

### naive, I/O (IoProfiler)

Всего I/O: 1952.0 МБ.

| Метод (лист стека) | Self, МБ | Self, % |
|---|---:|---:|
| `org.lab.extmem.CountingInputStream.read` | 976.00 | 50.0 |
| `org.lab.extmem.CountingOutputStream.write` | 976.00 | 50.0 |

### optimized, I/O (IoProfiler)

Всего I/O: 976.3 МБ.

| Метод (лист стека) | Self, МБ | Self, % |
|---|---:|---:|
| `org.lab.extmem.RecordWriter.flush` | 488.14 | 50.0 |
| `org.lab.extmem.RecordReader.refill` | 488.14 | 50.0 |

