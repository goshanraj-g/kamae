// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import Testing
@testable import Kitae

/// Weigh-ins, the profile, and the week's workouts.
struct BodyTests {
    @Test func theBodyTablesLeaveRoomsVersionAlone() throws {
        let database = try KitaeDatabase.temporary()
        let (version, hash, tables) = try database.read { db in
            (
                try Int.fetchOne(db, sql: "PRAGMA user_version"),
                try String.fetchOne(db, sql: "SELECT identity_hash FROM room_master_table WHERE id = 42"),
                try String.fetchAll(db, sql: "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'body_%' ORDER BY name")
            )
        }
        #expect(version == Schema.version)
        #expect(hash == Schema.identityHash)
        #expect(tables == ["body_measurements", "body_profile"])
    }

    @Test func aDayHasOneWeighIn() throws {
        let database = try KitaeDatabase.temporary()
        try database.write { db in
            try BodyStore.save(db, date: 100, weightKg: 80, bodyFatPercent: nil)
            try BodyStore.save(db, date: 100, weightKg: 79.5, bodyFatPercent: 18)
            try BodyStore.save(db, date: 98, weightKg: 81, bodyFatPercent: nil)
        }
        var log = try database.read(BodyStore.log)
        #expect(log.entries.map(\.date) == [98, 100])
        #expect(log.entries.last?.weightKg == 79.5 && log.entries.last?.bodyFatPercent == 18)

        // Moving a weigh-in to another day takes it off its old day.
        let moved = try #require(log.entries.first)
        try database.write { db in
            try BodyStore.save(db, date: 99, weightKg: 81, bodyFatPercent: nil, replacing: moved.id)
        }
        log = try database.read(BodyStore.log)
        #expect(log.entries.map(\.date) == [99, 100])

        // Without a weight or body fat, the day has nothing.
        try database.write { db in
            try BodyStore.save(db, date: 100, weightKg: nil, bodyFatPercent: nil)
        }
        #expect(try database.read(BodyStore.log).entries.map(\.date) == [99])
    }

    @Test func theProfileIsSavedAsAndroidWouldReadIt() throws {
        let database = try KitaeDatabase.temporary()
        let profile = BodyProfile(heightCm: 178, birthDate: 9630, sex: .female, activityLevel: .moderatelyActive)
        try database.write { db in try BodyStore.save(db, profile: profile) }
        #expect(try database.read(BodyStore.log).profile == profile)
        let row = try #require(try database.read { db in try Row.fetchOne(db, sql: "SELECT * FROM body_profile") })
        #expect(row["id"] as Int64 == 1)
        #expect(row["sex"] as String == "Female")
        #expect(row["activityLevel"] as String == "ModeratelyActive")
    }

    @Test func aBackupFromAndroidGetsTheBodyTables() throws {
        let database = try KitaeDatabase.temporary()
        try database.write { db in try BodyStore.save(db, date: 100, weightKg: 80, bodyFatPercent: nil) }
        // Room's tables only, as Kitae for Android makes them.
        let android = try KitaeDatabase.newFile()
        try KitaeDatabase.makeVersion10(at: android)
        try database.replaceContents(with: android)
        let log = try database.read(BodyStore.log)
        #expect(log.entries.isEmpty)
        try database.write { db in try BodyStore.save(db, date: 101, weightKg: 79, bodyFatPercent: nil) }
        #expect(try database.read(BodyStore.log).entries.count == 1)
    }

    @Test func aDayUsesTheLastWeightBeforeIt() {
        let log = BodyLog(entries: [
            BodyEntry(id: 1, date: 10, weightKg: 80, bodyFatPercent: 20),
            BodyEntry(id: 2, date: 20, weightKg: nil, bodyFatPercent: 19),
            BodyEntry(id: 3, date: 30, weightKg: 78, bodyFatPercent: nil),
        ])
        #expect(log.weightKg(on: 5) == 80)
        #expect(log.weightKg(on: 25) == 80)
        #expect(log.weightKg(on: 30) == 78)
        #expect(log.bodyFatPercent(on: 25) == 19)
        #expect(log.latestWeight?.id == 3)
        #expect(log.entries[0].leanKg == 64)
        #expect(BodyLog().weightKg(on: 10) == nil)
    }

    @Test func ageCountsWholeYears() {
        let profile = BodyProfile(birthDate: 9630) // 14 May 1996
        #expect(profile.age(on: 9630 + 365 * 30 + 6) == 29) // 7 May 2026
        #expect(profile.age(on: 9630 + 365 * 30 + 8) == 30) // 15 May 2026
    }

    private func workout(minutes: Int?, sets: Int, date: Int = 100) -> WorkoutSummary {
        WorkoutSummary(id: 1, date: date, planID: nil, dayID: nil, dayName: "Legs", isFinished: true,
                       startedAt: minutes == nil ? nil : 0, finishedAt: minutes.map { Int64($0) * 60_000 },
                       setCount: sets, doneCount: sets)
    }

    @Test func theWeekAddsUpItsWorkouts() {
        let first = workout(minutes: 60, sets: 1)
        var second = workout(minutes: 30, sets: 1)
        second.id = 2
        // Skipped, with no set done, and without its times, from older Android data.
        var skipped = workout(minutes: 20, sets: 0)
        skipped.id = 3
        var untimed = workout(minutes: nil, sets: 1)
        untimed.id = 4
        let totals = WorkoutTotals([first, second, skipped, untimed])
        #expect(totals.workouts == 3 && totals.minutes == 90)
        #expect(WorkoutTotals([]) == WorkoutTotals())
    }

    @Test func weeksStartOnThePhonesFirstDay() {
        // 1 January 1970 was a Thursday.
        #expect(startOfWeek(0, firstWeekday: 1) == -4) // Sunday
        #expect(startOfWeek(0, firstWeekday: 2) == -3) // Monday
        #expect(startOfWeek(3, firstWeekday: 1) == 3) // Sunday 4 January
    }

    @Test func bodyWeightsAndPercentagesAreShownToATenth() {
        let kilograms = WeightFormatter(unit: .kilograms, decimals: .point)
        #expect(kilograms.body(kilograms: 78.44) == "78.4 kg")
        #expect(kilograms.percent(18) == "18%")
        #expect(kilograms.percent(18.25) == "18.3%")
        let pounds = WeightFormatter(unit: .pounds, decimals: .comma)
        #expect(pounds.body(kilograms: 80) == "176,4 lb")
        #expect(HeightFormatter(unit: .pounds).string(centimetres: 180) == "5 ft 11 in")
        #expect(HeightFormatter(unit: .kilograms).string(centimetres: 179.6) == "180 cm")
    }
}
