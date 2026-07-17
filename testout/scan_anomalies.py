import sys
import re
import collections

if len(sys.argv) < 2:
    print("Usage: python3 scan_anomalies.py <path_to_file>")
    sys.exit(1)

file_path = sys.argv[1]

# Table lines typically start with '[number/number]'
table_line_pattern = re.compile(r'^\s*\[\d+/\d+\]')

records = []
with open(file_path, 'r') as f:
    for line_idx, line in enumerate(f, 1):
        if table_line_pattern.match(line):
            parts = [p.strip() for p in line.split('|')]
            if len(parts) >= 6:
                try:
                    records.append({
                        'line_num': line_idx,
                        'line': line.strip(),
                        'table': parts[0],
                        'current_seq': int(parts[1]) if parts[1].isdigit() else None,
                        'meta_checkpoint': int(parts[2]) if parts[2].isdigit() else None,
                        'checkpoint_time': parts[3],
                        'last_record_seq': int(parts[4]) if parts[4].isdigit() else None,
                        'journal': parts[5]
                    })
                except ValueError:
                    pass

if not records:
    print("No table records found in this file.")
    sys.exit(0)

# Determine the standard/common baseline values
checkpoint_times = [r['checkpoint_time'] for r in records if r['checkpoint_time']]
journals = [r['journal'] for r in records if r['journal']]

common_chk_time = collections.Counter(checkpoint_times).most_common(1)[0][0] if checkpoint_times else None
common_journal = collections.Counter(journals).most_common(1)[0][0] if journals else None

print(f"File: {file_path}")
print(f"Common Checkpoint Time Baseline: {common_chk_time}")
print(f"Common Journal Baseline:        {common_journal}")
print("-" * 60)

matched_any = False
for r in records:
    reasons = []
    
    # Rule 1: Last Record Seq > Current Seq
    if r['last_record_seq'] is not None and r['current_seq'] is not None:
        if r['last_record_seq'] > r['current_seq']:
            reasons.append(f"Last Record Seq ({r['last_record_seq']}) > Current Seq ({r['current_seq']})")
            
    # Rule 2: Meta Checkpoint > Current Seq
    if r['meta_checkpoint'] is not None and r['current_seq'] is not None:
        if r['meta_checkpoint'] > r['current_seq']:
            reasons.append(f"Meta Checkpoint ({r['meta_checkpoint']}) > Current Seq ({r['current_seq']})")
            
    # Rule 3: Checkpoint Time is not the same as others
    if r['checkpoint_time'] != common_chk_time:
        reasons.append(f"Checkpoint Time ({r['checkpoint_time']}) != baseline ({common_chk_time})")
        
    # Rule 4: Using different Journal (Receiver)
    if r['journal'] != common_journal:
        reasons.append(f"Journal ({r['journal']}) != baseline ({common_journal})")
        
    if reasons:
        matched_any = True
        print(f"Line {r['line_num']}: {r['table']}")
        for reason in reasons:
            print(f"  - {reason}")
        print()

if not matched_any:
    print("No records match the anomaly criteria.")
