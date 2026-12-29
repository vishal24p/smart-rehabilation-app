"""
Generate reference kinematics and rehab session trajectories using Python SessionProcessor.
Outputs JSON test fixtures for verifying pure Kotlin DSP implementation within +/-0.05 deg.
"""

import json
import math
import os
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO_ROOT / 'android/app/src/main/python'))
sys.path.insert(0, str(REPO_ROOT / 'test/python'))

from rehab_session import SessionProcessor
from test_rehab_session import Rig, config


def run_scenario(name, axis=1, sign=1, offsets=(0, 0), dt_list=None, peaks=(60, 60), bias=0.0):
    rig = Rig(axis=axis, sign=sign, offsets=offsets, dt=50000 if not dt_list else dt_list[0])
    
    records = []
    
    def record_step(sample, res):
        records.append({
            'sample': sample,
            'expected_angle': res.get('angle_deg'),
            'expected_rom': res.get('rom_deg'),
            'expected_state': res.get('state'),
            'expected_cycles': res.get('cycles'),
        })

    # Standing (must satisfy >= 3.0s and >= 60 samples)
    rig.processor.command('standing')
    standing_sec = max(3.1, 61.0 * rig.dt / 1e6)
    standing_count = round(standing_sec * 1e6 / rig.dt)
    for i in range(standing_count):
        s = rig.sample(0, 0, 100, bias=bias)
        res = rig.processor.process(s)
        record_step(s, res)
    assert rig.processor.state == 'movement_ready', f"Standing failed in {name}: state={rig.processor.state}"

    # Movement calibration
    rig.processor.command('movement')
    feed_count = round(0.35 * 1e6 / rig.dt)
    for i in range(feed_count):
        if dt_list:
            rig.dt = dt_list[(i + standing_count) % len(dt_list)]
        s = rig.sample(0, 0, 100, bias=bias)
        res = rig.processor.process(s)
        record_step(s, res)

    step_idx = standing_count + feed_count
    for cal_peak in (peaks[0], peaks[0]):
        # Ramp up over 1.0s
        elapsed = 0.0
        start = rig.previous[0]
        while elapsed < 1.0:
            if dt_list:
                rig.dt = dt_list[step_idx % len(dt_list)]
            step_idx += 1
            cur_dt = rig.dt / 1e6
            elapsed += cur_dt
            fraction = min(1.0, elapsed / 1.0)
            s = rig.sample(start + (cal_peak - start) * fraction, 0, 100, bias=bias)
            res = rig.processor.process(s)
            record_step(s, res)
        # Feed peak (hold for 0.6s)
        elapsed = 0.0
        while elapsed < 0.6:
            if dt_list:
                rig.dt = dt_list[step_idx % len(dt_list)]
            step_idx += 1
            elapsed += rig.dt / 1e6
            s = rig.sample(cal_peak, 0, 100, bias=bias)
            res = rig.processor.process(s)
            record_step(s, res)
        # Ramp down over 1.0s
        elapsed = 0.0
        start = rig.previous[0]
        while elapsed < 1.0:
            if dt_list:
                rig.dt = dt_list[step_idx % len(dt_list)]
            step_idx += 1
            cur_dt = rig.dt / 1e6
            elapsed += cur_dt
            fraction = min(1.0, elapsed / 1.0)
            s = rig.sample(start + (0 - start) * fraction, 0, 100, bias=bias)
            res = rig.processor.process(s)
            record_step(s, res)
        # Feed upright (hold for 0.6s)
        elapsed = 0.0
        while elapsed < 0.6:
            if dt_list:
                rig.dt = dt_list[step_idx % len(dt_list)]
            step_idx += 1
            elapsed += rig.dt / 1e6
            s = rig.sample(0, 0, 100, bias=bias)
            res = rig.processor.process(s)
            record_step(s, res)

    finish_res = rig.processor.command('finish_movement')
    assert finish_res['state'] == 'ready', f"Movement finish failed in {name}: {finish_res}"

    # Start session
    start_res = rig.processor.command('start')
    assert start_res['state'] == 'active', f"Start failed in {name}: {start_res}"

    # Execute exercise cycles
    for cyc_peak in peaks:
        # Ramp up
        elapsed = 0.0
        start = rig.previous[0]
        while elapsed < 1.0:
            if dt_list:
                rig.dt = dt_list[step_idx % len(dt_list)]
            step_idx += 1
            cur_dt = rig.dt / 1e6
            elapsed += cur_dt
            fraction = min(1.0, elapsed / 1.0)
            s = rig.sample(start + (cyc_peak - start) * fraction, 0, 100, bias=bias)
            res = rig.processor.process(s)
            record_step(s, res)
        # Feed peak (hold for 0.6s)
        elapsed = 0.0
        while elapsed < 0.6:
            if dt_list:
                rig.dt = dt_list[step_idx % len(dt_list)]
            step_idx += 1
            elapsed += rig.dt / 1e6
            s = rig.sample(cyc_peak, 0, 100, bias=bias)
            res = rig.processor.process(s)
            record_step(s, res)
        # Ramp down
        elapsed = 0.0
        start = rig.previous[0]
        while elapsed < 1.0:
            if dt_list:
                rig.dt = dt_list[step_idx % len(dt_list)]
            step_idx += 1
            cur_dt = rig.dt / 1e6
            elapsed += cur_dt
            fraction = min(1.0, elapsed / 1.0)
            s = rig.sample(start + (0 - start) * fraction, 0, 100, bias=bias)
            res = rig.processor.process(s)
            record_step(s, res)
        # Feed upright (hold for 0.6s)
        elapsed = 0.0
        while elapsed < 0.6:
            if dt_list:
                rig.dt = dt_list[step_idx % len(dt_list)]
            step_idx += 1
            elapsed += rig.dt / 1e6
            s = rig.sample(0, 0, 100, bias=bias)
            res = rig.processor.process(s)
            record_step(s, res)

    end_res = rig.processor.command('end')
    assert end_res['state'] == 'ended'

    return {
        'name': name,
        'config': config(axis, sign),
        'summary': end_res.get('summary'),
        'steps': records
    }


def main():
    scenarios = []

    print("Generating Scenario 1: Standard Y-axis, sign +1, 50Hz (20ms), 3 cycles (55, 75, 45 deg)...")
    scenarios.append(run_scenario('standard_y_axis_50hz', axis=1, sign=1, offsets=(0, 0), peaks=(55, 75, 45), dt_list=[20000]))

    print("Generating Scenario 2: Standard Y-axis, sign +1, 20Hz (50ms), 2 cycles (60, 60 deg)...")
    scenarios.append(run_scenario('standard_y_axis_20hz', axis=1, sign=1, offsets=(0, 0), peaks=(60, 60), dt_list=[50000]))

    print("Generating Scenario 3: X-axis, sign +1, offsets (173, -37), 2 cycles (65, 50 deg)...")
    scenarios.append(run_scenario('x_axis_offset', axis=0, sign=1, offsets=(173.0, -37.0), peaks=(65, 50), dt_list=[50000]))

    print("Generating Scenario 4: Z-axis, sign -1, offsets (-45, 90), 2 cycles (85, 70 deg)...")
    scenarios.append(run_scenario('z_axis_offset_negative', axis=2, sign=-1, offsets=(-45.0, 90.0), peaks=(85, 70), dt_list=[50000]))

    print("Generating Scenario 5: Low frequency 10Hz (100ms), 2 cycles (60, 60 deg)...")
    scenarios.append(run_scenario('low_freq_10hz', axis=1, sign=1, offsets=(0, 0), peaks=(60, 60), dt_list=[100000]))

    print("Generating Scenario 6: Gyro bias drift (+1.8 dps), 2 cycles (60, 60 deg)...")
    scenarios.append(run_scenario('gyro_bias', axis=1, sign=1, offsets=(0, 0), bias=1.8, peaks=(60, 60), dt_list=[50000]))

    out_dir = REPO_ROOT / 'android/app/src/test/resources'
    out_dir.mkdir(parents=True, exist_ok=True)
    out_file = out_dir / 'reference_trajectories.json'

    total_samples = sum(len(sc['steps']) for sc in scenarios)
    print(f"Total samples generated: {total_samples}")

    with open(out_file, 'w', encoding='utf-8') as f:
        json.dump(scenarios, f, separators=(',', ':'))

    print(f"Wrote reference fixtures to {out_file} ({out_file.stat().st_size} bytes)")


if __name__ == '__main__':
    main()
