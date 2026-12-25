package main

/*
#include <stdint.h>
#include <stddef.h>
#include <stdlib.h>

typedef struct {
	int32_t mode;        // 0 = analytic, 1 = full (reserved)
	int32_t dry_run;     // 1 = синтетические метрики микро-теста
	int32_t runs;        // reserved
	int32_t episodes;    // reserved; 0 = не строить RL-датасет
	int32_t micro_cpu;   // reserved
	int32_t reserved0;   // должен быть 0
	double  timeout_sec; // дедлайн расчёта, сек; 0 = без таймаута
} cap_options;

typedef struct {
	int32_t code;        // 0 OK, 1 invalid input, 2 internal, 3 unsupported, 4 timeout
	int32_t reserved0;
	char*   json;        // отчёт UTF-8 на успехе, NULL на ошибке
	int64_t json_len;    // длина без NUL
	char*   message;     // человекочитаемая ошибка, NULL на успехе
	int64_t message_len;
	int64_t elapsed_ms;
} cap_result;

_Static_assert(sizeof(cap_options) == 32, "cap_options must be 32 bytes");
_Static_assert(sizeof(cap_result) == 48, "cap_result must be 48 bytes");
_Static_assert(offsetof(cap_result, json) == 8, "json offset");
_Static_assert(offsetof(cap_result, json_len) == 16, "json_len offset");
_Static_assert(offsetof(cap_result, message) == 24, "message offset");
_Static_assert(offsetof(cap_result, message_len) == 32, "message_len offset");
_Static_assert(offsetof(cap_result, elapsed_ms) == 40, "elapsed_ms offset");
*/
import "C"

import (
	"errors"
	"fmt"
	"time"
	"unsafe"

	"github.com/mgfallen/init-capacity-planner/pkg/capacity"
)

// maxSpecBytes — грубая защита от случайной передачи огромного буфера в
// нативную библиотеку. Точный лимит задаёт HTTP-слой.
const maxSpecBytes = 16 << 20

//export CapacityVersion
func CapacityVersion(buf *C.char, cap C.int32_t) C.int32_t {
	v := capacity.Version()
	n := C.int32_t(len(v))
	if buf == nil || cap < n+1 {
		return n
	}
	dst := unsafe.Slice((*byte)(unsafe.Pointer(buf)), int(cap))
	copy(dst, v)
	dst[len(v)] = 0
	return n
}

//export CapacityPlan
func CapacityPlan(spec *C.char, opts *C.cap_options, out *C.cap_result) (code C.int32_t) {
	if out == nil {
		return 2
	}
	resetResult(out)

	defer func() {
		if r := recover(); r != nil {
			code = C.int32_t(2)
			setMessage(out, fmt.Sprintf("panic: %v", r))
		}
	}()

	if spec == nil {
		code = C.int32_t(1)
		setMessage(out, "spec is NULL")
		return code
	}

	specText := C.GoString(spec)
	if len(specText) > maxSpecBytes {
		code = C.int32_t(1)
		setMessage(out, fmt.Sprintf("spec is too large: %d bytes (limit %d)", len(specText), maxSpecBytes))
		return code
	}

	options := capacity.Options{}
	if opts != nil {
		options.Mode = capacity.Mode(opts.mode)
		options.DryRun = opts.dry_run != 0
		options.Runs = int(opts.runs)
		options.Episodes = int(opts.episodes)
		options.MicroCPU = int(opts.micro_cpu)
		options.Timeout = time.Duration(float64(opts.timeout_sec) * float64(time.Second))
	}

	report, elapsed, err := capacity.PlanJSON([]byte(specText), options)
	out.elapsed_ms = C.int64_t(elapsed.Milliseconds())
	if err != nil {
		code = errorCode(err)
		setMessage(out, err.Error())
		return code
	}
	setJSON(out, string(report))
	return 0
}

//export CapacityStringFree
func CapacityStringFree(p *C.char) {
	if p != nil {
		C.free(unsafe.Pointer(p))
	}
}

func resetResult(out *C.cap_result) {
	out.code = 0
	out.reserved0 = 0
	out.json = nil
	out.json_len = 0
	out.message = nil
	out.message_len = 0
	out.elapsed_ms = 0
}

func setJSON(out *C.cap_result, s string) {
	out.json = C.CString(s)
	out.json_len = C.int64_t(len(s))
}

func setMessage(out *C.cap_result, s string) {
	out.message = C.CString(s)
	out.message_len = C.int64_t(len(s))
}

func errorCode(err error) C.int32_t {
	var ce *capacity.Error
	if !errors.As(err, &ce) {
		return 2
	}
	switch ce.Kind {
	case capacity.KindInvalidSpec:
		return 1
	case capacity.KindInternal:
		return 2
	case capacity.KindUnsupported:
		return 3
	case capacity.KindTimeout:
		return 4
	default:
		return 2
	}
}

func main() {}
