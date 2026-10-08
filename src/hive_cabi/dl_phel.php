<?php
/** Standalone PHP FFI fallback for Phel while its bootstrap cannot load .cljc. */
declare(strict_types=1);

final class HiveCabiPhelPort
{
    private FFI $ffi;
    private bool $closed = false;

    public function __construct(public readonly string $library, string $path)
    {
        try {
            $this->ffi = FFI::cdef(
                'char* hive_call(const char* op, const char* request_json); void hive_free(char*);',
                $path
            );
        } catch (Throwable $e) {
            throw new RuntimeException('ffi: cannot open ' . $path . ': ' . $e->getMessage(), 0, $e);
        }
    }

    public function call(string $op, array $request): array
    {
        if ($this->closed) {
            return ['ok' => false, 'error' => 'port closed', 'error/type' => 'native/unavailable'];
        }
        try {
            $ptr = $this->ffi->hive_call($op, json_encode((object) $request, JSON_THROW_ON_ERROR));
            if (FFI::isNull($ptr)) {
                throw new RuntimeException('hive_call returned NULL');
            }
            try {
                $answer = json_decode(FFI::string($ptr), true, 512, JSON_THROW_ON_ERROR);
                if (!is_array($answer) || !isset($answer['ok']) || !is_bool($answer['ok'])) {
                    throw new RuntimeException('malformed native envelope');
                }
                return $answer;
            } finally {
                $this->ffi->hive_free($ptr);
            }
        } catch (Throwable $e) {
            return ['ok' => false, 'error' => $this->library . ': ' . $e->getMessage(), 'error/type' => 'native/failed'];
        }
    }

    public function close(): void
    {
        $this->closed = true;
    }
}
