// Synthetic fixture written for EVO 2.2.
const rows = [{ id: "synthetic-1", part: 5 }];
pushSet("synthetic", rows);
const generated = rows.map(row => row);
const corrections = { first: generated };
pushSet("synthetic-corrections", corrections);
