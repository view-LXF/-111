"""Common checks for paired Android and loudspeaker evidence, never an ADB entry point."""
from math import isfinite
import re

from report import check


REVIEW_BUDGET_MS = 6000
REVIEW_PATHS = frozenset({'dialect', 'denoise', 'consensus', 'queue_pair'})
COUNTS = ('cues', 'high', 'review', 'stream_ms', 'review_ms', 'total_ms',
          'active', 'frames', 'pss_kib', 'max_frame_ms')


def unsigned(value):
    return type(value) is int and value >= 0


def bounded(value, low, high):
    return type(value) in (int, float) and low <= value <= high and isfinite(value)


def check_device(device):
    check(set(device) == {'model', 'api', 'abi', 'apkSha256', 'device'}, 'Unexpected device fields')
    check(device['device'] in ('phone', 'emulator') and unsigned(device['api']) and device['api'] > 0
          and device['abi'] in ('arm64-v8a', 'armeabi-v7a', 'x86', 'x86_64')
          and isinstance(device['model'], str) and re.fullmatch(r'[\w .()+-]{1,80}', device['model'])
          and isinstance(device['apkSha256'], str) and re.fullmatch('[a-f0-9]{64}', device['apkSha256']),
          'Invalid Android device metadata')


def check_measurement(row, strict):
    """One stream pass, followed by an optional review on misses only. Letter review is off."""
    check(all(unsigned(row[k]) for k in COUNTS) and row['pss_kib'] > 0
          and 0 < row['frames'] and row['active'] <= row['frames']
          and row['stream_ms'] + row['review_ms'] == row['total_ms'], 'Timing or count')
    stream = 'AUTO' if row['cues'] + row['high'] else 'REVIEW' if row['review'] else 'MISS'
    first = row['first_input_ms']
    # Offsets are in the padded input clock. A review alone is not an earlier stream hit.
    check(type(first) is int and (first == -1 if stream == 'MISS' else 0 <= first <= 50 * row['frames']),
          'Invalid first input offset')
    path = row['path']
    check(isinstance(path, str) and (path in ('none', 'timeout') or path in REVIEW_PATHS
          or (strict and path == 'queue_retry')), 'Unknown or disabled review path')
    check(row['stream'] == stream and (path == 'none' or stream == 'MISS'), 'Incompatible stream decision')
    if stream == 'MISS':
        check((path == 'timeout') == (row['review_ms'] > REVIEW_BUDGET_MS), 'Review deadline mismatch')
    expected = stream if path in ('none', 'timeout') else 'REVIEW'
    check(row['decision'] == expected, 'Incompatible final decision')
