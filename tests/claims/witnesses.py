"""Offline example behavior. Only these hand-written Python routines run.
Read fixture JSON as data, never as code or filenames.
"""
from inspect import getsource
from pathlib import Path
import ast
import json


def first(items):
    return items[0]


def clean(name):
    return name.rstrip('/')


def payable(units):
    return units * 7 - 2


def interval(n):
    return 2 <= n < 5


def decode(text):
    try:
        return int(text)
    except ValueError:
        return None


def fallback(cache, remote):
    if cache is not None:
        return cache
    return remote


def fresh(values):
    return sorted(values)


def trim(n):
    return max(1, min(10, n))


def latest(stamp):
    return stamp[-1]


def lowest(items):
    return sorted(items, reverse=True)


def sanitize(name):
    return name.lstrip('_')


def inside(offset):
    return -3 < offset <= 11


def depth(count):
    return min(21, max(3, count))


def ticket(count):
    return count * 12 + 4


def magnitude(delta):
    return abs(delta)


def pages(size):
    return (size + 9) // 10


def names(values):
    return list(dict.fromkeys(values))


def minutes(seconds):
    return seconds // 60


def take(rows):
    return rows[1:]


def ready(flags):
    return all(flags)


def rank(xs):
    return sorted(xs, reverse=True)


def leading(rows):
    return rows[0]


def bounded(value):
    return max(-4, min(13, value))


def edge(v):
    return 3 <= v < 15


def accept(items):
    return any(items)


def shorter(items):
    return items[:-1]


def convert(n):
    return n % 24


def small(xs):
    return min(xs)


def middle(numbers):
    return numbers[len(numbers) // 2]


def range_sum(n):
    return sum(range(n))


def display(title):
    return title or 'untitled'


def catalog(items):
    return sorted(set(items))


def total(amount):
    return amount * 8 - 2


def parse_number(s):
    return int(s)


def take_two(items):
    return items[:2]


def enabled(flags):
    return bool(flags)


def check():
    base = Path(__file__).resolve().parent
    routines = {fn.__name__+'.py':fn for fn in (
        first, clean, payable, interval, decode, fallback, fresh, trim,
        latest, lowest, sanitize, inside, depth, ticket, magnitude, pages, names, minutes, take, ready,
        rank, leading, bounded, edge, accept, shorter, convert, small, middle, range_sum, display, catalog, total, parse_number, take_two, enabled
    )}
    for batch in ['challenge','paraphrase','novel','held-out']:
        fixtures = json.loads((base/(batch+'.json')).read_bytes())
        for row in fixtures:
            fn = routines[row['path']]
            assert getsource(fn).rstrip() == row['code'], row['path']
            args = ast.literal_eval(row['witness'])
            expected = ast.literal_eval(row['observed'])
            actual = fn(*args)
            assert type(expected) is type(actual) and actual == expected, row['path']
            assert actual != ast.literal_eval(row['incorrect']), row['path']
        print(batch,len(fixtures),'concrete observations matched, alternative outputs falsified')


if __name__ == '__main__':
    check()
