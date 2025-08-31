
import requests
import sys
from pprint import pprint

# Replace with your actual Google Maps Places API key
API_KEY = 'AIzaSyDsdKSjMG6krDRvaQwcCM0Th-IRzt0Q0uk'
PLACES_URL = 'https://maps.googleapis.com/maps/api/place/textsearch/json'

def places_text_search(query, location=None):
    # Default to Oslo coordinates if not provided
    if location is None:
        # Oslo: 59.9139° N, 10.7522° E
        location = (59.9139, 10.7522)
    lat, lng = location
    params = {
        'query': query,
        'location': f'{lat},{lng}',
        'radius': 50000,  # 50km radius
        'key': API_KEY
    }
    response = requests.get(PLACES_URL, params=params)
    if response.status_code != 200:
        print(f"Error: HTTP {response.status_code} {response.json()}")
        return None
    data = response.json()
    pprint(data)
    if data.get('status') != 'OK':
        print(f"Data Error: {data.get('status')}")
        return None
    results = data.get('results', [])
    if not results:
        print("No results found.")
        return None
    place = results[0]
    print(f"Name: {place.get('name')}")
    print(f"Address: {place.get('formatted_address')}")
    location = place.get('geometry', {}).get('location', {})
    print(f"Latitude: {location.get('lat')}")
    print(f"Longitude: {location.get('lng')}")
    return place

if __name__ == '__main__':
    # Example query and Oslo coordinates for easier testing
    example_query = "Apple Store"
    example_location = (59.9139, 10.7522)  # Oslo
    if len(sys.argv) < 2:
        print(f"No query provided. Using example: '{example_query}' with Oslo coordinates {example_location}")
        query = example_query
        location = example_location
    else:
        query = sys.argv[1]
        if len(sys.argv) >= 4:
            try:
                lat = float(sys.argv[2])
                lng = float(sys.argv[3])
                location = (lat, lng)
            except ValueError:
                print("Invalid coordinates. Using default (Oslo).")
                location = example_location
        else:
            location = example_location
    places_text_search(query, location)
