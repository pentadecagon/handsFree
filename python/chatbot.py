import google.generativeai as genai
import os
import requests
import json
import sys
from math import radians, sin, cos, sqrt, atan2
from dotenv import load_dotenv
from pprint import pprint

# Load environment variables from .env file
load_dotenv()

MY_LAT, MY_LONG = 59.945121, 10.782328

GEMINI_API_KEY = os.environ.get("GEMINI_API_KEY")
MAPS_API_KEY = os.environ.get("GOOGLE_MAPS_API_KEY")
if not GEMINI_API_KEY:
    raise ValueError("GEMINI_API_KEY not found in environment variables.")
if not MAPS_API_KEY:
    raise ValueError("GOOGLE_MAPS_API_KEY not found in environment variables.")
OPENROUTESERVICE_API_KEY = os.environ.get("OPENROUTESERVICE_API_KEY")
if not OPENROUTESERVICE_API_KEY:
    raise ValueError("OPENROUTESERVICE_API_KEY not found in environment variables.")

def haversine_distance(lat1, lon1, lat2, lon2):
    """Calculate the distance between two points in kilometers."""
    R = 6371.0  # Radius of Earth in kilometers

    lat1_rad = radians(lat1)
    lon1_rad = radians(lon1)
    lat2_rad = radians(lat2)
    lon2_rad = radians(lon2)

    dlon = lon2_rad - lon1_rad
    dlat = lat2_rad - lat1_rad

    a = sin(dlat / 2)**2 + cos(lat1_rad) * cos(lat2_rad) * sin(dlon / 2)**2
    c = 2 * atan2(sqrt(a), sqrt(1 - a))

    distance = R * c
    return distance

def search_maps(query: str):
    """
    Searches for a nearby place using the Google Maps Places API near the current location.

    Args:
        query: The search query (e.g., "Apple store in New York").

    Returns:
        A list of found places, with each place being a dictionary
        containing name, address, place_id, and straight distance.
    """
    print(f"Searching for: {query}")

    #radius = 1000  # 1kmy radius

    url = f"https://maps.googleapis.com/maps/api/place/textsearch/json?query={query}&location={MY_LAT},{MY_LONG}&key={MAPS_API_KEY}"

    response = requests.get(url)
    response.raise_for_status()  # Raise an exception for bad status codes
    places = response.json()

    results = []
    for place in places.get("results", []):
        place_lat = place["geometry"]["location"]["lat"]
        place_lon = place["geometry"]["location"]["lng"]
        distance = haversine_distance(MY_LAT, MY_LONG, place_lat, place_lon)
        results.append({
            "name": place.get("name"),
            "address": place.get("formatted_address"),
            "place_id": place.get("place_id"),
            "distance_km": round(distance, 2),
            "latitude": place_lat,
            "longitude": place_lon
        })
    
    # Pretty-print the results for debugging
    print("--- Search Results ---")
    print(json.dumps(results[:5], indent=2))
    print("----------------------")

    # Return a limited number of results to keep the response concise
    return json.dumps({"results": results[:5]})


def get_route(latitude: float, longitude: float):
    """
    Gets the route to a location using openrouteservice.

    Args:
        latitude: The latitude of the destination.
        longitude: The longitude of the destination.
    
    Returns:
        The route information, including surface quality and slope.
    """
    print(f"Getting route to: {latitude}, {longitude}")
    
    headers = {
        'Authorization': OPENROUTESERVICE_API_KEY,
        'Content-Type': 'application/json'
    }
    
    # Define the request body
    body = {
        "coordinates": [[MY_LONG, MY_LAT], [longitude, latitude]],
        "instructions": "true",
        "elevation": "true",
        "extra_info": [
            "surface",
            "steepness"
        ]
    }

    pprint("--- Route Request Body ---")
    pprint(body)

    # Make the API request
    response = requests.post(
        "https://api.openrouteservice.org/v2/directions/cycling-regular/geojson",
        json=body,
        headers=headers
    )
    response.raise_for_status()
    
    # Return the route data
    pprint(response.json())
    return response.json()

def main():
    """
    The main function to run the chatbot.y
    """
    genai.configure(api_key=GEMINI_API_KEY)    # System prompt to define the bot's role and behavior
    system_prompt = (
        '''You are a navigation chatbot that assists that 1. helps users to find places, 
        and 2. provides navigation instructions. You start by introducing yourself as 
        "I'm your Hands-free navigator", and ask where the user wants to go.
        You must use the search_maps tool to identify the target location, ask for clarification and confirmation as necessary.
        When the user confirms a location, you should use the get_route tool to get the route, then you explain the route to the user and answer questions.
        '''
    )

    # Model configuration
    generation_config = {
        "temperature": 0.7,
        "top_p": 1,
        "top_k": 1,
        "max_output_tokens": 2048,
    }

    model = genai.GenerativeModel(
        model_name="gemini-2.5-flash",
        generation_config=generation_config,
        tools=[search_maps, get_route],
        system_instruction=system_prompt
    )

    chat = model.start_chat(enable_automatic_function_calling=True)

    # Let the bot introduce itself based on the system prompt
    intro_response = chat.send_message("Hello")
    print(f"Bot: {intro_response.text}")

    user_input = "The nearest supermarket"
    while True:
        response = chat.send_message(user_input)

        # The final response after function calling is in the text part.
        # With automatic function calling, there should always be a text response.
        if not response.text:
            raise ValueError("Bot returned an empty response.")
        print(f"Bot: {response.text}")

        user_input = input("Me: ")


if __name__ == "__main__":
    main()
