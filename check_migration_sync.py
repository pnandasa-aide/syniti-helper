import os
import sys
import jpype
from pathlib import Path

# Setup paths for JT400 and qadmcli
sys.path.append("/home/ubuntu/_qoder/qadmcli/src")
sys.path.append("/home/ubuntu/_qoder/qadmcli")

from qadmcli.config import load_config
from qadmcli.db.connection import AS400ConnectionManager

# Load env variables from gs-vercount/.env
env_path = Path("/home/ubuntu/_qoder/gs-vercount/.env")
env_vars = {}
if env_path.exists():
    with open(env_path) as f:
        for line in f:
            if line.strip() and not line.startswith("#"):
                k, v = line.strip().split("=", 1)
                env_vars[k.strip()] = v.strip().strip("'").strip('"')

# Start JVM
jt400_path = "/home/ubuntu/_qoder/lib/lib/java8/jt400.jar"
if not jpype.isJVMStarted():
    jpype.startJVM(jpype.getDefaultJVMPath(), classpath=[jt400_path])

# Configure connection
conn_config = {
    "as400": {
        "host": env_vars.get("AS400_HOST", "161.82.146.249"),
        "username": env_vars.get("AS400_USER", "user001"),
        "password": env_vars.get("AS400_PASSWORD", "pwdN03xpr")
    }
}
config_obj = load_config(Path("/home/ubuntu/_qoder/qadmcli/config/connection.yaml"))

def check_migration():
    import pyodbc
    
    # Credentials
    mssql_host = env_vars.get("MSSQL_HOST", "192.168.13.62")
    mssql_db = env_vars.get("MSSQL_DATABASE", "GSTargetDB")
    mssql_user = env_vars.get("MSSQL_USER", "gstgdblogin")
    mssql_pass = env_vars.get("MSSQL_PASSWORD", "tar53t@dm1n")
    
    print("1. QUERYING NEW JOURNAL SEQUENCE NUMBER ON AS400...")
    with AS400ConnectionManager(config_obj) as as400_conn:
        # Get active receiver and last sequence
        jrn_query = """
            SELECT JOURNAL_RECEIVER_NAME, LAST_SEQUENCE_NUMBER 
            FROM QSYS2.JOURNAL_RECEIVER_INFO 
            WHERE STATUS = 'ATTACHED' AND JOURNAL_LIBRARY = 'TBLIBTST' AND JOURNAL_NAME = 'QSQJRN'
        """
        cursor = as400_conn.execute(jrn_query)
        jrn_row = cursor.fetchone()
        if jrn_row:
            print(f"   Attached Receiver: {str(jrn_row[0]).strip()}")
            print(f"   Current Sequence Number: {jrn_row[1]}")
        else:
            print("   Could not retrieve journal receiver details.")
            
        print("\n2. COMPARING MAX RRN VALUES...")
        # Get Max RRN from AS400 source
        src_max_query = "SELECT MAX(RRN(A)) FROM TBLIBTST.DEMOTABLETEST_4 A"
        cursor = as400_conn.execute(src_max_query)
        src_max = cursor.fetchone()[0]
        
        # Connect to MSSQL target via pyodbc
        conn_str = f"DRIVER={{ODBC Driver 18 for SQL Server}};SERVER={mssql_host};DATABASE={mssql_db};UID={mssql_user};PWD={mssql_pass};TrustServerCertificate=yes;Encrypt=yes;"
        mssql_conn = pyodbc.connect(conn_str, timeout=5)
        mssql_cursor = mssql_conn.cursor()
        
        # Get Max RRN (which is the Primary Key RRN column on the target table)
        tgt_max_query = "SELECT MAX(RRN) FROM dbo.DEMOTABLETEST_4"
        mssql_cursor.execute(tgt_max_query)
        tgt_max = mssql_cursor.fetchone()[0]
        
        print(f"   Source (AS400) Max RRN: {src_max}")
        print(f"   Target (MSSQL) Max RRN: {tgt_max}")
        
        print("\n3. COMPARING SUBSET OF ROWS (AS400 RRN VS. TARGET MSSQL RRN PK)...")
        # Fetch 5 sample rows from AS400
        sample_query = "SELECT ID, RRN(A) FROM TBLIBTST.DEMOTABLETEST_4 A FETCH FIRST 5 ROWS ONLY"
        cursor = as400_conn.execute(sample_query)
        samples = cursor.fetchall()
        
        print(f"   {'ID':<12} | {'Source RRN':<12} | {'Target RRN (PK)':<15} | Status")
        print("   " + "-"*52)
        for row in samples:
            row_id = row[0]
            src_rrn = row[1]
            
            # Query MSSQL target RRN for this ID (using ? placeholder for pyodbc)
            mssql_cursor.execute("SELECT RRN FROM dbo.DEMOTABLETEST_4 WHERE ID = ?", (row_id,))
            tgt_row = mssql_cursor.fetchone()
            tgt_rrn = tgt_row[0] if tgt_row else "NOT FOUND"
            
            status = "MATCH" if str(src_rrn) == str(tgt_rrn) else "MISMATCH!"
            print(f"   {row_id:<12} | {src_rrn:<12} | {str(tgt_rrn):<15} | {status}")
            
        mssql_conn.close()

if __name__ == "__main__":
    check_migration()
