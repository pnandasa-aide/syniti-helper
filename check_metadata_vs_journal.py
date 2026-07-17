import os
import sys
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta
import jpype
from pathlib import Path

# Helper for converting .NET ticks to Python datetime
EPOCH_START = datetime(1, 1, 1)

def dotnet_ticks_to_dt(ticks: int) -> datetime:
    try:
        return EPOCH_START + timedelta(seconds=ticks / 10_000_000)
    except Exception:
        return None

def parse_metadata(xml_path):
    print(f"Parsing metadata file: {xml_path}")
    tree = ET.parse(xml_path)
    root = tree.getroot()
    
    # 1. Collect connections
    connections = {}
    for conn in root.findall(".//DBMMConnections"):
        cid = conn.find("ConnectionID").text
        name = conn.find("Name").text
        db_type = conn.find("Type").text  # 3 = DB2, etc.
        connections[cid] = {"name": name, "type": db_type}
        print(f"Connection ID {cid}: {name} (Type: {db_type})")
        
    # 2. Collect schemas
    schemas = {}
    for sch in root.findall(".//DBMMSchemas"):
        sid = sch.find("SchemaID").text
        name = sch.find("Name").text
        schemas[sid] = name
        
    # 3. Collect tables
    tables = {}
    for tbl in root.findall(".//DBMMTables"):
        tid = tbl.find("TableID").text
        name = tbl.find("Name").text
        cid = tbl.find("ConnectionID").text
        sid = tbl.find("SchemaID").text
        schema_name = schemas.get(sid, "UNKNOWN")
        tables[tid] = {
            "name": name,
            "connection_id": cid,
            "schema_id": sid,
            "schema_name": schema_name,
            "full_name": f"{schema_name}.{name}".strip()
        }
        
    # 4. Collect replications
    replications = {}
    for rep in root.findall(".//DBMMReplications"):
        rid = rep.find("ReplicationID").text
        name = rep.find("Name").text
        src_tid = rep.find("SrcTableID").text
        trg_tid = rep.find("TrgTableID").text
        replications[rid] = {
            "name": name,
            "src_table_id": src_tid,
            "trg_table_id": trg_tid
        }
        
    # 5. Collect replication statuses (checkpoints)
    repl_statuses = []
    for rs in root.findall(".//DBMMReplStatuses"):
        rid = rs.find("ReplicationID").text
        tx_id = rs.find("TransactionID").text if rs.find("TransactionID") is not None else None
        tx_ts = rs.find("TransactionTS").text if rs.find("TransactionTS") is not None else None
        props = rs.find("Properties").text if rs.find("Properties") is not None else ""
        
        rep_info = replications.get(rid, {})
        src_table = tables.get(rep_info.get("src_table_id"), {})
        trg_table = tables.get(rep_info.get("trg_table_id"), {})
        
        # Parse ticks to readable datetime
        dt_val = None
        if tx_ts and tx_ts.isdigit():
            dt_val = dotnet_ticks_to_dt(int(tx_ts))
            
        repl_statuses.append({
            "replication_id": rid,
            "rep_name": rep_info.get("name"),
            "src_table": src_table.get("full_name", "UNKNOWN"),
            "src_table_name": src_table.get("name", "UNKNOWN"),
            "src_schema": src_table.get("schema_name", "UNKNOWN"),
            "trg_table": trg_table.get("full_name", "UNKNOWN"),
            "transaction_id": tx_id,
            "transaction_ts": tx_ts,
            "transaction_dt": dt_val,
            "properties": props
        })
        
    return repl_statuses

def query_as400_journal_info(statuses):
    # Setup classpath for JT400 and qadmcli
    jt400_path = "/home/ubuntu/_qoder/lib/lib/java8/jt400.jar"
    if not jpype.isJVMStarted():
        jpype.startJVM(jpype.getDefaultJVMPath(), classpath=[jt400_path])

    sys.path.append("/home/ubuntu/_qoder/qadmcli/src")
    sys.path.append("/home/ubuntu/_qoder/qadmcli")

    from qadmcli.config import load_config
    from qadmcli.db.connection import AS400ConnectionManager

    config_path = "/home/ubuntu/_qoder/qadmcli/config/connection.yaml"
    if not os.path.exists(config_path):
        config_path = "/home/ubuntu/_qoder/gs-vercount/config/connection.yaml"
        
    config = load_config(Path(config_path))
    
    as400_user = os.getenv("AS400_USER")
    as400_pass = os.getenv("AS400_PASSWORD")
    if as400_user or as400_pass:
        config.as400 = config.as400.copy_with_overrides(
            user=as400_user or config.as400.user,
            password=as400_pass or config.as400.password,
        )

    os.environ["JT400_JAR"] = jt400_path

    print("\nConnecting to AS400 to query live journal status...")
    results = []
    with AS400ConnectionManager(config) as conn:
        for status in statuses:
            src_schema = status["src_schema"]
            src_table = status["src_table_name"]
            props = status["properties"] or ""
            
            if src_schema == "UNKNOWN" or src_table == "UNKNOWN":
                print(f"Skipping unknown table for ReplID: {status['replication_id']}")
                continue
                
            # Parse journal settings from Properties tag
            j_lib = src_schema
            j_name = "QSQJRN" # default fallback
            for part in props.split(";"):
                if "=" in part:
                    k, v = part.split("=", 1)
                    k_str = k.strip().lower()
                    if k_str == "journallibrary":
                        j_lib = v.strip().upper()
                    elif k_str == "journalname":
                        j_name = v.strip().upper()
                        
            print(f"Checking journal status for {src_schema}.{src_table} on journal {j_lib}.{j_name}...")
            
            # Query the table's journal info
            try:
                # 1. Resolve system short name
                system_name = src_table
                sys_name_query = """
                    SELECT SYSTEM_TABLE_NAME 
                    FROM QSYS2.SYSTABLES 
                    WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?
                """
                cursor = conn.execute(sys_name_query, (src_schema, src_table))
                sys_row = cursor.fetchone()
                if sys_row and sys_row[0]:
                    system_name = str(sys_row[0]).strip()
                    
                # 2. Get attached receiver name
                receiver_name = "UNKNOWN"
                rcv_query = """
                    SELECT JOURNAL_RECEIVER_NAME 
                    FROM QSYS2.JOURNAL_RECEIVER_INFO 
                    WHERE STATUS = 'ATTACHED' AND JOURNAL_LIBRARY = ? AND JOURNAL_NAME = ?
                """
                cursor = conn.execute(rcv_query, (j_lib, j_name))
                rcv_row = cursor.fetchone()
                if rcv_row and rcv_row[0]:
                    receiver_name = str(rcv_row[0]).strip()

                # 3. Query DISPLAY_JOURNAL for sequence (restricted to current attached receiver for speed)
                display_jrn_query = """
                    SELECT SEQUENCE_NUMBER, ENTRY_TIMESTAMP
                    FROM TABLE(QSYS2.DISPLAY_JOURNAL(
                        JOURNAL_LIBRARY => ?, 
                        JOURNAL_NAME => ?,
                        STARTING_RECEIVER_LIBRARY => ?,
                        STARTING_RECEIVER_NAME => ?
                    )) AS X
                    WHERE OBJECT LIKE ?
                    ORDER BY SEQUENCE_NUMBER DESC
                    FETCH FIRST 1 ROW ONLY
                """
                cursor = conn.execute(display_jrn_query, (j_lib, j_name, j_lib, receiver_name, f"%{system_name}%"))
                row = cursor.fetchone()
                
                if row:
                    results.append({
                        **status,
                        "live_journal_lib": j_lib,
                        "live_journal_name": j_name,
                        "live_receiver": receiver_name,
                        "live_sequence": int(row[0]) if row[0] is not None else None,
                        "live_attach_ts": str(row[1]).strip() if row[1] else None
                    })
                else:
                    results.append({
                        **status,
                        "live_journal_lib": j_lib,
                        "live_journal_name": j_name,
                        "live_receiver": receiver_name,
                        "live_sequence": None,
                        "live_attach_ts": None
                    })
            except Exception as e:
                print(f"Error querying journal {j_lib}.{j_name} for {src_schema}.{src_table}: {e}")
                results.append({
                    **status,
                    "live_journal_lib": j_lib,
                    "live_journal_name": j_name,
                    "live_receiver": "ERROR",
                    "live_sequence": None,
                    "live_attach_ts": None,
                    "error": str(e)
                })
                
    return results

def display_comparison(results):
    print("\n" + "="*130)
    print("COMPARISON: SYNITI REPLICATION METADATA CHECKPOINT VS. AS400 LIVE JOURNAL")
    print("="*130)
    
    header = f"{'ReplID':<8} | {'Src Table':<25} | {'Journal (Receiver)':<28} | {'Metadata Seq':<12} | {'Live Seq':<12} | {'Diff':<8} | {'Metadata TS (UTC)':<20}"
    print(header)
    print("-" * 130)
    
    for r in results:
        meta_seq = r["transaction_id"]
        live_seq = r["live_sequence"]
        
        diff = "N/A"
        if meta_seq and meta_seq.isdigit() and live_seq is not None:
            diff = live_seq - int(meta_seq)
            
        meta_dt_str = r["transaction_dt"].strftime("%Y-%m-%d %H:%M:%S") if r["transaction_dt"] else "N/A"
        jrn_display = f"{r.get('live_journal_lib')}.{r.get('live_journal_name')} ({r.get('live_receiver')})"
        
        print(f"{r['replication_id']:<8} | {r['src_table']:<25} | {jrn_display:<28} | {meta_seq or 'N/A':<12} | {str(live_seq) or 'N/A':<12} | {str(diff):<8} | {meta_dt_str:<20}")
        
    print("="*130)

if __name__ == "__main__":
    import sys
    xml_path = "/home/ubuntu/_qoder/syniti/Metadata_20260702offline.xml"
    if len(sys.argv) > 1:
        xml_path = sys.argv[1]
    statuses = parse_metadata(xml_path)
    results = query_as400_journal_info(statuses)
    display_comparison(results)
