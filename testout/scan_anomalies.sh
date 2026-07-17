#!/usr/bin/env bash

if [ "$#" -lt 1 ]; then
    echo "Usage: $0 <path_to_file>"
    exit 1
fi

FILE_PATH="$1"

if [ ! -f "$FILE_PATH" ]; then
    echo "Error: File not found: $FILE_PATH"
    exit 1
fi

awk -F'|' '
# Helper function to trim whitespace
function trim(str) {
    gsub(/^[ \t\r\n]+|[ \t\r\n]+$/, "", str);
    return str;
}

# Match table rows that start with "[number/number]"
/^[ \t]*\[[0-9]+\/[0-9]+\]/ {
    count++
    table[count] = trim($1)
    current_seq[count] = trim($2)
    meta_chk[count] = trim($3)
    chk_time[count] = trim($4)
    last_rec[count] = trim($5)
    journal[count] = trim($6)
    line_num[count] = NR

    if (chk_time[count] != "") time_freq[chk_time[count]]++
    if (journal[count] != "") journal_freq[journal[count]]++
}

END {
    if (count == 0) {
        print "No table records found."
        exit 0
    }

    # Find the baseline Checkpoint Time
    max_time_count = 0; common_time = ""
    for (t in time_freq) {
        if (time_freq[t] > max_time_count) {
            max_time_count = time_freq[t]
            common_time = t
        }
    }

    # Find the baseline Journal Receiver
    max_journal_count = 0; common_journal = ""
    for (j in journal_freq) {
        if (journal_freq[j] > max_journal_count) {
            max_journal_count = journal_freq[j]
            common_journal = j
        }
    }

    print "File: " FILENAME
    print "Common Checkpoint Time Baseline: " common_time
    print "Common Journal Baseline:        " common_journal
    print "------------------------------------------------------------"

    matched_any = 0
    for (i = 1; i <= count; i++) {
        reasons = ""
        
        # Rule 1: Last Record Seq > Current Seq
        if (last_rec[i] ~ /^[0-9]+$/ && current_seq[i] ~ /^[0-9]+$/) {
            if (last_rec[i] + 0 > current_seq[i] + 0) {
                reasons = reasons "\n  - Last Record Seq (" last_rec[i] ") > Current Seq (" current_seq[i] ")"
            }
        }
        
        # Rule 2: Meta Checkpoint > Current Seq
        if (meta_chk[i] ~ /^[0-9]+$/ && current_seq[i] ~ /^[0-9]+$/) {
            if (meta_chk[i] + 0 > current_seq[i] + 0) {
                reasons = reasons "\n  - Meta Checkpoint (" meta_chk[i] ") > Current Seq (" current_seq[i] ")"
            }
        }
        
        # Rule 3: Checkpoint Time is not the same as others
        if (chk_time[i] != common_time) {
            reasons = reasons "\n  - Checkpoint Time (" chk_time[i] ") != baseline (" common_time ")"
        }
        
        # Rule 4: Using different Journal
        if (journal[i] != common_journal) {
            reasons = reasons "\n  - Journal (" journal[i] ") != baseline (" common_journal ")"
        }

        if (reasons != "") {
            matched_any = 1
            print "Line " line_num[i] ": " table[i] reasons
        }
    }

    if (matched_any == 0) {
        print "No records match the anomaly criteria."
    }
}
' "$FILE_PATH"
