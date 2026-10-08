<?php
/** Diagnostic PHP FFI oracle while Phel cannot bootstrap its .cljc loader. */
declare(strict_types=1);
require __DIR__ . '/../../src/hive_cabi/dl_phel.php';

$native = getenv('HIVE_POLYGLOT_NATIVE');
if (!$native) {
    fwrite(STDERR, "HIVE_POLYGLOT_NATIVE must point to the native libraries\n");
    exit(2);
}
$failures = 0;
foreach (['vectorcraft' => 'ui.tool.list', 'autopdf' => 'capabilities'] as $library => $operation) {
    $port = new HiveCabiPhelPort($library, "$native/lib$library.so");
    foreach (['ops', $operation, '__unknown_hive_cabi_op__'] as $op) {
        $answer = $port->call($op, []);
        if ($answer['ok'] !== ($op !== '__unknown_hive_cabi_op__')) {
            ++$failures;
        }
        $canonical = function (mixed $value) use (&$canonical): mixed {
            if (!is_array($value)) {
                return $value;
            }
            if (!array_is_list($value)) {
                ksort($value, SORT_STRING);
            }
            return array_map($canonical, $value);
        };
        echo 'ORACLE ', json_encode($canonical([$library, $op, $answer]), JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR), "\n";
    }
    $times = [];
    for ($i = 0; $i < 21; ++$i) {
        $start = hrtime(true);
        $port->call('ops', []);
        $times[] = (hrtime(true) - $start) / 1_000_000;
    }
    sort($times);
    echo 'MEDIAN ', $library, ' ', $times[10], "\n";
    $port->close();
    if ($port->call('ops', [])['error/type'] !== 'native/unavailable') {
        ++$failures;
    }
}
exit($failures ? 1 : 0);
