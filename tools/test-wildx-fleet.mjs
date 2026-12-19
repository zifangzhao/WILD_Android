// Offline compatibility check. Pass a dashboard src path for a separate checkout.
// Exercises exactly the frontend code also used by WILDX_console/Tests/WildFleetDashboard.mjs.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { runInNewContext } from "node:vm";

const src = process.argv[2] ?? "web-dashboard/firebase-hosting/src";
const main = readFileSync(join(src, "main.jsx"), "utf8");
const details = readFileSync(join(src, "device-details.js"), "utf8").replace(/^export function /gm, "function ");
const start = main.indexOf("const MissingDeviceAfterMs");
const end = main.indexOf("function storagePresentation");
assert(start > 0 && end > start);
let now = 1_800_000_000_000;
const model = runInNewContext(details + "\n" + main.slice(start, end) +
  "\n({fleetReportFromDocument,groupDevicesByName,retainRecentStationTelemetry,deviceNeedsAttention,isMissingDevice})",
  { Date: { now: () => now } });
const parse = (id, data) => model.fleetReportFromDocument({id, data: () => data});
const group = (reports, previous = []) => model.retainRecentStationTelemetry(previous, model.groupDevicesByName(reports, previous))[0];

function sample(entry, index) {
  const [station, seen, upload, kind, age = seen] = entry.split(":");
  const np = {version: 2, probeMask: 2, reportedAtMs: now - age * 1000,
    state: {record: 3, complete: 5, fault: 255, preparing: 2}[kind], fault: kind === "fault" ? 9 : null};
  return parse("id" + index, {
    displayName: index === 0 ? "WILDX_Lab7" : " wildx_lab7 ", gatewayId: station, gatewayType: station,
    connected: !["adv", "lost"].includes(kind), recording: ["record", "usb", "preparing"].includes(kind),
    hostState: {adv: "Advertising", unknown: "BLE · status unknown", lost: "Disconnected",
      usb: "USB · Connected", usbIdle: "USB · Connected"}[kind] || "BLE · " + kind,
    recordingSeconds: 123, lastSeenAtMs: now - seen * 1000, lastPublishedAtMs: now - upload * 1000,
    deviceDetails: {neuropixels: np}
  });
}

const matrix = readFileSync(new URL("../app/src/test/resources/wild-fleet.tsv", import.meta.url), "utf8")
  .split(/\r?\n/).filter(line => line.trim() && !line.startsWith("#"));
for (const line of matrix) {
  const [name, inputs, rows, linked, recording] = line.split(/\s+/);
  const reports = inputs.split(",").map(sample);
  for (const order of [reports, [...reports].reverse()]) {
    const device = group(order);
    assert.equal(device.stationReports.length, Number(rows), name);
    assert.equal(device.connected, linked === "1", name);
    assert.equal(device.recording, recording === "1", name);
    assert.equal(device.stationReports.filter(r => r.recording).length, Number(recording), name);
    assert.equal(device.deviceDetails.neuropixels.probeMask, 2, name);
  }
}

const active = sample("pc:1:1:record", 0);
const disconnected = sample("pc:1:0:lost", 0);
const first = group([active]);
const lost = group([{...disconnected, recordingSeconds: null}], [first]);
assert.equal(lost.recording, false);
assert.equal(lost.stationReports[0].recordingSeconds, 123);
assert.equal(lost.stationReports[0].deviceDetails.neuropixels.state, undefined);
assert.equal(group([{...disconnected, recordingSeconds: 0}], [first]).stationReports[0].recordingSeconds, 0);
assert.equal(group([{...sample("phone:0:0:adv", 0), recordingSeconds: null}], [first]).stationReports[0].recordingSeconds, null);
const fault = group([sample("pc:1:1:fault", 0)]);
assert(model.deviceNeedsAttention(fault));
assert(!model.deviceNeedsAttention(group([disconnected], [fault])));
const legacy = parse("ce", {displayName: "CE64X_01", gatewayId: "old", hostState: "Advertising",
  lastSeenAtMs: now, lastPublishedAtMs: now, recordingSeconds: 27});
assert(group([legacy]).recording);
const oldConsole = {...legacy, connected:true, recording:true, lastSeenAtMs:now - 7_200_000, hostState:"Recording"};
assert(group([oldConsole]).recording);
assert(!model.isMissingDevice(group([oldConsole]),now));
assert(!group([{...legacy, statusAdvertisedAtMs: now, recording: false}]).recording);
now += 31 * 60_000;
assert(!group([active], [first]).recording);
assert(model.isMissingDevice(group([active]), now));
console.log("PASS", matrix.length, "shared cases in both input orders; station-specific sparse updates, faults, CE fallback and timer expiry.");
