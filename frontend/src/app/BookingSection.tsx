"use client";

import React, { useState, useEffect } from "react";
import Link from "next/link";
import { useTodayDate, getTodayDateString, getNextDay } from "./dateUtils";
import EnquiryModal from "./EnquiryModal";
import { PackageId, DEFAULT_PACKAGE_ID } from "./pricingData";

type RoomAvailability = {
  code: string;
  name: string;
  baseGuests: number;
  maxGuests: number;
  availableUnits: number;
};

type BookingPaymentTerms = {
  choice: "FULL_ONLY" | "ADVANCE_OR_FULL";
  advancePercent: number;
  remainingPercent: number;
  daysUntilCheckIn: number;
  paymentRequiredForConfirmation: boolean;
};

type LiveAvailability = {
  checkIn: string;
  checkOut: string;
  instantBookingEnabled: boolean;
  paymentTerms: BookingPaymentTerms;
  rooms: RoomAvailability[];
};

export default function BookingSection() {
	const today = useTodayDate();
	const [checkIn, setCheckIn] = useState("");
	const [checkOut, setCheckOut] = useState("");
	const [guests, setGuests] = useState("2 guests");
	const [selectedRoom, setSelectedRoom] = useState("No specific preference");
	const [selectedPackage, setSelectedPackage] = useState<PackageId>(DEFAULT_PACKAGE_ID);
	const [isModalOpen, setIsModalOpen] = useState(false);
	const [availability, setAvailability] = useState<LiveAvailability | null>(null);
	const [availabilityError, setAvailabilityError] = useState("");
	const [checkingAvailability, setCheckingAvailability] = useState(false);
	const liveAvailabilityEnabled = process.env.NEXT_PUBLIC_AVAILABILITY_ENABLED === "true";

	const checkOutMin = checkIn ? getNextDay(checkIn) : (today ? getNextDay(today) : undefined);

	// Listen for custom "open-enquiry" events (e.g. from room cards or explore buttons)
	useEffect(() => {
		const handleOpenEnquiry = (event: Event) => {
			const customEvent = event as CustomEvent<{ room?: string; packageId?: PackageId }>;
			if (customEvent.detail?.room) {
				setSelectedRoom(customEvent.detail.room);
			}
			if (customEvent.detail?.packageId) {
				setSelectedPackage(customEvent.detail.packageId);
			}
			setIsModalOpen(true);
		};

		window.addEventListener("open-enquiry-modal", handleOpenEnquiry);
		return () => window.removeEventListener("open-enquiry-modal", handleOpenEnquiry);
	}, []);

	const handleCheckInChange = (e: React.ChangeEvent<HTMLInputElement>) => {
		const newCheckIn = e.target.value;
		setAvailability(null);
		setAvailabilityError("");
		setCheckIn(newCheckIn);

		const currentToday = getTodayDateString();
		if (newCheckIn && newCheckIn >= currentToday) {
			const nextDay = getNextDay(newCheckIn);
			if (checkOut && checkOut <= newCheckIn) {
				setCheckOut(nextDay);
			}
		} else {
			const defaultNext = getNextDay(currentToday);
			if (checkOut && checkOut < defaultNext) {
				setCheckOut(defaultNext);
			}
		}
	};

	const checkAvailability = async () => {
		if (!checkIn || !checkOut || checkOut <= checkIn) {
			setAvailabilityError("Choose a check-in and a later check-out date.");
			setAvailability(null);
			return;
		}
		setCheckingAvailability(true);
		setAvailability(null);
		setAvailabilityError("");
		try {
			const query = new URLSearchParams({ checkIn, checkOut });
			const response = await fetch(`/api/public/availability?${query}`, { cache: "no-store" });
			if (!response.ok) {
				setAvailabilityError(
					response.status === 400
						? "Please check your stay dates."
						: "Live availability is currently unavailable. You can still send an enquiry."
				);
				return;
			}
			const data = (await response.json()) as LiveAvailability;
			if (!Array.isArray(data.rooms)) throw new Error("Invalid availability response");
			setAvailability(data);
		} catch {
			setAvailabilityError("Unable to check live availability right now. Please enquire directly.");
		} finally {
			setCheckingAvailability(false);
		}
	};

	const handleOpenModal = (e: React.MouseEvent) => {
		e.preventDefault();
		setIsModalOpen(true);
	};

	return (
		<>
			<section className="booking-wrap" id="booking" aria-label="Check availability and enquire about your stay">
				<div className="booking-panel">
					<div className="booking-intro">
						<span className="booking-icon" aria-hidden="true">✳</span>
						<div>
							<strong>Make yourself at home</strong>
							<p>Start planning your next stay.</p>
						</div>
					</div>

					<label className="booking-field" htmlFor="booking-checkin">
						<span>CHECK-IN</span>
						<input
							id="booking-checkin"
							type="date"
							name="checkIn"
							aria-label="Check-in date"
							min={today || undefined}
							value={checkIn}
							onChange={handleCheckInChange}
						/>
					</label>

					<label className="booking-field" htmlFor="booking-checkout">
						<span>CHECK-OUT</span>
						<input
							id="booking-checkout"
							type="date"
							name="checkOut"
							aria-label="Check-out date"
							min={checkOutMin}
							value={checkOut}
							onChange={(e) => { setCheckOut(e.target.value); setAvailability(null); setAvailabilityError(""); }}
						/>
					</label>

					<label className="booking-field guest-field" htmlFor="booking-guests">
						<span>GUESTS</span>
						<select
							id="booking-guests"
							name="guests"
							aria-label="Number of guests"
							value={guests}
							onChange={(e) => setGuests(e.target.value)}
						>
							<option value="1 guest">1 guest</option>
							<option value="2 guests">2 guests</option>
							<option value="3 guests">3 guests</option>
							<option value="4 guests">4 guests</option>
							<option value="5+ guests">5+ guests (Multi-room)</option>
						</select>
					</label>

					<div className="booking-actions">
{liveAvailabilityEnabled && (
						<button type="button"
							className="btn-explore-cta"
							disabled={checkingAvailability || !checkIn || !checkOut}
							onClick={checkAvailability}
							id="check-live-availability">
							<span>{checkingAvailability ? "Checking rooms…" : "Check Live Availability"}</span>
							<span aria-hidden="true">↗</span>
						</button>
						)}
						<button
							type="button"
							className="btn-enquire-cta"
							onClick={handleOpenModal}
							id="enquire-now-button"
						>
							<span>Enquire About Your Stay</span>
							<span className="cta-arrow" aria-hidden="true">✦</span>
						</button>

						<Link href="/rooms" className="btn-explore-cta" id="explore-rooms-link">
							<span>Explore Now</span>
							<span aria-hidden="true">→</span>
						</Link>
					</div>
				</div>

				<div aria-live="polite" className="mx-auto max-w-5xl px-4">
					{availabilityError && (
						<p role="status" className="my-3 text-sm text-[#825b30]">{availabilityError}</p>
					)}
					{availability && (
						<div className="my-4 rounded-xl border border-[#cdd7ca] bg-[#f7f8f4] p-4 text-[#263c32]">
							<p className="font-semibold">Rooms available for your selected dates</p>
							<ul className="mt-3 grid gap-2 sm:grid-cols-2">
								{availability.rooms.map((room) => (
									<li key={room.code} className="flex justify-between rounded-lg bg-white p-3 text-sm">
										<span>{room.name}</span>
										<strong>{room.availableUnits > 0 ? `${room.availableUnits} available` : "Sold out"}</strong>
									</li>
								))}
							</ul>
							{availability.paymentTerms && (
								<div className="mt-4 rounded-lg border border-[#ded8cb] bg-white p-3 text-sm">
									<p className="font-semibold">Your booking payment choices</p>
									{availability.paymentTerms.choice === "ADVANCE_OR_FULL" ? (
										<p className="mt-1">For a check-in at least 3 calendar days away, choose full payment or pay an {availability.paymentTerms.advancePercent}% advance, with the remaining {availability.paymentTerms.remainingPercent}% payable at check-in.</p>
									) : (
										<p className="mt-1">Full payment is required to confirm a booking for these dates. An advance-only option is not available.</p>
									)}
									<p className="mt-2 text-xs text-[#68746b]">Submitting an enquiry does not reserve a room. Online booking confirmation will be available only after secure checkout and verified payment are enabled.</p>
								</div>
							)}
							<p className="mt-3 text-xs text-[#68746b]">
								Availability may change before confirmation. This check does not reserve a room or confirm payment.
								 Enquire directly to request a booking.
							</p>
						</div>
					)}
				</div>
				<p className="booking-note">
					Enquire without a commitment. A room is reserved only when you complete the confirmed booking process and the required payment is verified.
				</p>
			</section>

			<EnquiryModal
				isOpen={isModalOpen}
				onClose={() => setIsModalOpen(false)}
				initialCheckIn={checkIn}
				initialCheckOut={checkOut}
				initialGuests={guests}
				initialRoom={selectedRoom}
				initialPackage={selectedPackage}
			/>
		</>
	);
}
