#pragma once
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>

struct Reading {
  char key[17], name[21], label[21];
  int pct;
  char footer[25];
  bool celebrate;
};

struct Feed {
  static constexpr int limit = 48;
  Reading rows[limit] = {
      {"aaaaaaaa00000001", "Claude", "5h session", 72, "Resets in 2h 18m",
       false},
      {"aaaaaaaa00000002", "Claude", "Weekly", 43, "Resets in 3d 6h", false},
      {"bbbbbbbb00000001", "Codex", "5h session", 18, "Resets in 48m", false},
      {"bbbbbbbb00000002", "Codex", "Weekly", 86, "Resets in 4d 1h", false},
      {"cccccccc00000001", "Copilot", "Monthly", 56, "Resets in 2d 4h", false},
      {"cccccccc00000002", "Copilot", "Premium", 9, "Resets in 2d 4h", false}};
  int size = 6, index = 0;
  bool selected[limit]{};
  const Reading &current() const { return rows[index]; }
  static bool same(const Reading &a, const Reading &b) {
    return !strncmp(a.key, b.key, 8);
  }
  void turn(int dir) {
    int i = index;
    do {
      i = (i + dir + size) % size;
      if (!same(rows[i], current())) {
        for (int j = 0; j < size; j++)
          if (same(rows[i], rows[j]) && selected[j]) {
            index = j;
            return;
          }
        while (i > 0 && same(rows[i], rows[i - 1]))
          i--;
        index = i;
        return;
      }
    } while (i != index);
  }
  void press(int dir) {
    int i = index;
    do {
      i = (i + dir + size) % size;
    } while (!same(rows[i], current()));
    selected[index] = false;
    selected[i] = true;
    index = i;
  }
  bool apply(const char *body) {
    // Validate the entire snapshot before replacing any current reading.
    static Reading next[limit];
    bool chosen[limit]{};
    int n = 0, pick = -1, fallback = -1;
    while (*body) {
      if (n == limit)
        return false;
      auto &r = next[n];
      r = {};
      int consumed = 0, party = 0;
      if (sscanf(body, "%16[0-9a-f]|%20[^|]|%20[^|]|%3d|%24[^|]|%1d%n", r.key,
                 r.name, r.label, &r.pct, r.footer, &party, &consumed) != 6 ||
          strlen(r.key) != 16 || r.pct < -2 || r.pct > 100 || party > 1 ||
          !consumed)
        return false;
      body += consumed;
      if (*body && (*body++ != ';' || !*body))
        return false;
      for (int j = 0; j < n; j++)
        if (!strcmp(r.key, next[j].key))
          return false;
      for (int j = 0; j < size; j++)
        if (!strcmp(r.key, rows[j].key)) {
          chosen[n] = selected[j];
          if (j == index)
            pick = n;
        }
      if (fallback < 0 && same(r, current()))
        fallback = n;
      r.celebrate = party;
      n++;
    }
    if (!n)
      return false;
    size = n;
    index = pick >= 0 ? pick : fallback >= 0 ? fallback : 0;
    std::copy_n(next, n, rows);
    std::copy_n(chosen, n, selected);
    return true;
  }
};
