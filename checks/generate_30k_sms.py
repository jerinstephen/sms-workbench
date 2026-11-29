"""Reusable 30,000-SMS Backup & Restore XML generator for PerfCheck and emulator import testing."""

import argparse
import os
import random
from xml.sax.saxutils import escape

DEBITS_UPI = [
    ("VM-HDFCBK", "Rs. {amt}.00 debited from a/c XX1234 via UPI to {merchant} on {date}. Ref {ref}. Avl Bal Rs. {bal}."),
    ("AD-ICICIB", "ICICI Bank Acct XX5678 debited for Rs {amt}.00 on {date}; {merchant} credited. IMPS/UPI Ref {ref}. Avl Bal Rs {bal}."),
    ("AX-SBIUPI", "Dear UPI user A/C X9012 debited by {amt}.0 on date {date} trf to {merchant} Refno {ref}. If not u? call 1800111109."),
]

DEBITS_CARD = [
    ("VM-HDFCBK", "Rs {amt}.00 spent on HDFC Bank Card x9084 at {merchant} on {date}. Avl Limit Rs 145000."),
    ("VK-AXISBK", "INR {amt}.00 spent on Axis Bank Credit Card no. XX4321 at {merchant} on {date}. Avl Lmt INR 82000."),
]

CREDITS = [
    ("VM-HDFCBK", "Your a/c XX1234 is credited with INR {amt}.00 on {date} by {merchant}. Avl Bal INR {bal}."),
    ("AD-ICICIB", "ICICI Bank Acct XX5678 credited with Rs {amt}.00 on {date} from SALARY NEFT. Avl Bal Rs {bal}."),
]

BILLS = [
    ("VM-HDFCBK", "HDFC Bank Credit Card x9084 statement generated. Total amount due INR {amt}.00. Minimum amount due INR 850.00. Due date {date}."),
]

OTPS = [
    ("VM-HDFCBK", "OTP is {otp} for transaction of INR {amt}.00 at {merchant}. Valid for 5 mins. Do not share."),
    ("JD-AMAZON", "{otp} is your Amazon verification OTP. Do not share it with anyone."),
]

PROMOS = [
    ("AD-SWIGGY", "Flat 50% OFF on your next order! Use code HUNGRY50 today only."),
    ("VK-MYNTRA", "End of Reason Sale: extra 20% off on orders above Rs 1999. Shop now!"),
    ("AX-HDFCBK", "Pre-approved Personal Loan up to Rs 10,00,000 at 10.5% p.a. Apply now."),
]

MERCHANTS = [
    "SWIGGY", "ZOMATO", "AMAZON", "FLIPKART", "UBER", "OLA", "BIGBASKET",
    "BLINKIT", "AIRTEL", "JIO", "TANGEDCO", "NETFLIX", "SPOTIFY",
    "APOLLO PHARMACY", "INDIAN OIL", "RAHUL SHARMA", "ANANYA IYER",
]


def generate_xml(output_path: str, count: int = 30000, seed: int = 42) -> dict:
    rng = random.Random(seed)
    base_ms = 1764300000000  # ~Nov 2025/2026 epoch window
    counts = {"debit_upi": 0, "debit_card": 0, "credit": 0, "bill": 0, "otp": 0, "promo": 0, "duplicate": 0}
    last_financial = None

    os.makedirs(os.path.dirname(os.path.abspath(output_path)), exist_ok=True)
    with open(output_path, "w", encoding="utf-8") as f:
        f.write('<?xml version="1.0" encoding="UTF-8" standalone="yes" ?>\n')
        f.write(f'<smses count="{count}">\n')
        for i in range(count):
            ts = base_ms - (count - i) * 180_000  # ~3 min spacing (~62 days)
            date_str = f"{(i % 28) + 1:02d}-Nov-26"
            roll = rng.random()
            if last_financial and roll < 0.03:
                addr, body = last_financial
                counts["duplicate"] += 1
            elif roll < 0.30:
                tmpl_addr, tmpl = rng.choice(DEBITS_UPI)
                amt = rng.choice([85, 140, 220, 350, 485, 699, 1250, 2400])
                bal = 45000 + rng.randint(0, 30000)
                addr = tmpl_addr
                body = tmpl.format(amt=amt, merchant=rng.choice(MERCHANTS), date=date_str, ref=100000000000 + i, bal=bal)
                last_financial = (addr, body)
                counts["debit_upi"] += 1
            elif roll < 0.44:
                tmpl_addr, tmpl = rng.choice(DEBITS_CARD)
                amt = rng.choice([320, 599, 1200, 1899, 3499, 4999])
                addr = tmpl_addr
                body = tmpl.format(amt=amt, merchant=rng.choice(MERCHANTS), date=date_str)
                last_financial = (addr, body)
                counts["debit_card"] += 1
            elif roll < 0.50:
                tmpl_addr, tmpl = rng.choice(CREDITS)
                amt = rng.choice([1500, 3200, 12000, 65000])
                bal = 65000 + rng.randint(0, 40000)
                addr = tmpl_addr
                body = tmpl.format(amt=amt, merchant=rng.choice(["SALARY", "REFUND", "UPI-REFUND"]), date=date_str, bal=bal)
                last_financial = (addr, body)
                counts["credit"] += 1
            elif roll < 0.51:
                tmpl_addr, tmpl = BILLS[0]
                addr = tmpl_addr
                body = tmpl.format(amt=12400, date="08-Dec-26")
                last_financial = (addr, body)
                counts["bill"] += 1
            elif roll < 0.72:
                tmpl_addr, tmpl = rng.choice(OTPS)
                addr = tmpl_addr
                body = tmpl.format(otp=100000 + (i % 899999), amt=499, merchant=rng.choice(MERCHANTS))
                counts["otp"] += 1
            else:
                addr, body = rng.choice(PROMOS)
                counts["promo"] += 1
            f.write(
                f'  <sms protocol="0" address="{escape(addr)}" date="{ts}" type="1" '
                f'subject="null" body="{escape(body)}" read="1" status="-1" />\n'
            )
        f.write("</smses>\n")
    return counts


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Generate realistic 30,000-SMS XML dataset.")
    parser.add_argument("--out", default="checks/out/sms_30k.xml", help="Output XML path")
    parser.add_argument("--count", type=int, default=30000, help="Number of SMS messages")
    parser.add_argument("--seed", type=int, default=42, help="Random seed")
    args = parser.parse_args()
    summary = generate_xml(args.out, args.count, args.seed)
    print(f"Generated {args.count} SMS -> {args.out}: {summary}")
